package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.domain.EmailTemplate;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPrecheckRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckCheck;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckResult;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailInboxMessageMapper;
import com.pcb.leadintelligence.email.mapper.EmailSuppressionMapper;
import com.pcb.leadintelligence.email.mapper.EmailTemplateMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 逐目标预检服务（J13，API-10.03）：发送前只读检查，blocking 项阻止发送。
 *
 * <p>检查项（API-CONTRACT §10.3）：
 * <ol>
 *   <li>account：存在且启用 + SMTP 已试连成功（未试连/失败 → block）；</li>
 *   <li>template：存在且启用（直传内容时跳过）；</li>
 *   <li>variables：渲染 missing/unknown（missing → block，unknown → warn）；</li>
 *   <li>company：存在且未归档（archived → block）；</li>
 *   <li>contact：存在且未归档（archived → block）；</li>
 *   <li>suppression：退订/退信/无效/人工 → block；</li>
 *   <li>replies：未处理回复 → warn（提醒先处理收件箱）；</li>
 *   <li>limit：sentToday + queued ≥ dailyLimit → block；</li>
 *   <li>recipient：收件地址格式非法 → block。</li>
 * </ol>
 *
 * <p>预检不写任何表；结果随审批快照冻结（email_approvals.snapshot.checks）。
 */
@Service
public class EmailPrecheckService {

    private static final Logger log = LoggerFactory.getLogger(EmailPrecheckService.class);

    private final EmailAccountMapper accountMapper;
    private final EmailTemplateMapper templateMapper;
    private final EmailSuppressionMapper suppressionMapper;
    private final EmailInboxMessageMapper inboxMapper;
    private final CompanyMapper companyMapper;
    private final ContactMapper contactMapper;
    private final EmailTemplateService templateService;
    private final EmailRenderContextBuilder renderContextBuilder;

    public EmailPrecheckService(EmailAccountMapper accountMapper,
                                EmailTemplateMapper templateMapper,
                                EmailSuppressionMapper suppressionMapper,
                                EmailInboxMessageMapper inboxMapper,
                                CompanyMapper companyMapper,
                                ContactMapper contactMapper,
                                EmailTemplateService templateService,
                                EmailRenderContextBuilder renderContextBuilder) {
        this.accountMapper = accountMapper;
        this.templateMapper = templateMapper;
        this.suppressionMapper = suppressionMapper;
        this.inboxMapper = inboxMapper;
        this.companyMapper = companyMapper;
        this.contactMapper = contactMapper;
        this.templateService = templateService;
        this.renderContextBuilder = renderContextBuilder;
    }

    /** 执行全部检查并分类 blocking / warnings。 */
    public PrecheckResult precheck(long ownerId, EmailPrecheckRequest request) {
        List<PrecheckCheck> checks = new ArrayList<>();
        checks.add(checkAccount(ownerId, request));
        checks.add(checkTemplate(ownerId, request));
        checks.add(checkVariables(ownerId, request));
        checks.add(checkCompany(ownerId, request));
        checks.add(checkContact(ownerId, request));
        checks.add(checkSuppression(ownerId, request));
        checks.add(checkReplies(ownerId, request));
        checks.add(checkLimit(ownerId, request));
        checks.add(checkRecipient(request));
        List<PrecheckCheck> blocking = checks.stream()
                .filter(check -> "block".equals(check.state())).toList();
        List<PrecheckCheck> warnings = checks.stream()
                .filter(check -> "warn".equals(check.state())).toList();
        log.info("邮件预检完成 owner={} blocking={} warnings={}",
                ownerId, blocking.size(), warnings.size());
        return new PrecheckResult(checks, blocking, warnings);
    }

    /** 1) 账号：存在 + 启用 + SMTP 试连成功。 */
    private PrecheckCheck checkAccount(long ownerId, EmailPrecheckRequest request) {
        if (request.accountId() == null) {
            return check("account", "发件账号", "block", "未选择发件邮箱账号");
        }
        EmailAccount account = accountMapper.findById(ownerId, request.accountId());
        if (account == null) {
            return check("account", "发件账号", "block", "邮箱账号不存在: " + request.accountId());
        }
        if (!account.getEnabled()) {
            return check("account", "发件账号", "block", "邮箱账号已禁用，请先启用或更换账号");
        }
        if (!"CONNECTED".equals(account.getSmtpStatus())) {
            return check("account", "发件账号", "block",
                    "SMTP 未试连成功（当前 " + account.getSmtpStatus() + "），请先试连: "
                            + account.getSmtpMessage());
        }
        return check("account", "发件账号", "ok",
                "账号可用（" + account.getEmailAddress() + "，今日已发 " + account.getSentToday()
                        + " / 限额 " + account.getDailyLimit() + "）");
    }

    /** 2) 模板：存在且启用（直传 subject/body 时跳过模板检查）。 */
    private PrecheckCheck checkTemplate(long ownerId, EmailPrecheckRequest request) {
        if (request.templateId() == null) {
            return check("template", "邮件模板", "ok", "直传内容模式，未引用模板");
        }
        EmailTemplate template = templateMapper.findById(ownerId, request.templateId());
        if (template == null) {
            return check("template", "邮件模板", "block", "邮件模板不存在: " + request.templateId());
        }
        if (!template.getEnabled()) {
            return check("template", "邮件模板", "block", "邮件模板已停用，请更换模板或启用后重试");
        }
        return check("template", "邮件模板", "ok",
                "模板可用（" + template.getTemplateName() + " v" + template.getVersion() + "）");
    }

    /** 3) 变量：渲染 missing → block；unknown → warn。 */
    private PrecheckCheck checkVariables(long ownerId, EmailPrecheckRequest request) {
        Map<String, Object> context = renderContextBuilder.build(ownerId, request.companyId(),
                parseId(request.contactId()), request.accountId(), null);
        EmailTemplateService.RenderResult rendered = templateService.render(
                request.subject(), request.body(), context);
        if (!rendered.missing().isEmpty()) {
            return check("variables", "模板变量", "block",
                    "以下变量未提供取值，预览将保留占位符: " + String.join(", ", rendered.missing()));
        }
        if (!rendered.unknown().isEmpty()) {
            return check("variables", "模板变量", "warn",
                    "存在无法解析的引用: " + String.join(", ", rendered.unknown()));
        }
        return check("variables", "模板变量", "ok", "变量全部可渲染");
    }

    /** 4) 公司：存在且未归档。 */
    private PrecheckCheck checkCompany(long ownerId, EmailPrecheckRequest request) {
        if (request.companyId() == null) {
            return check("company", "目标公司", "ok", "未指定公司（草稿预览模式）");
        }
        Company company = companyMapper.findById(ownerId, request.companyId());
        if (company == null) {
            return check("company", "目标公司", "block", "公司不存在: " + request.companyId());
        }
        if (company.getArchivedAt() != null || "archived".equals(company.getState())) {
            return check("company", "目标公司", "block", "公司已归档，不能发送营销邮件");
        }
        return check("company", "目标公司", "ok", "公司有效（" + company.getCompanyName() + "）");
    }

    /** 5) 联系人：存在且未归档。 */
    private PrecheckCheck checkContact(long ownerId, EmailPrecheckRequest request) {
        Long contactId = parseId(request.contactId());
        if (contactId == null) {
            return check("contact", "目标联系人", "ok", "未指定联系人");
        }
        Contact contact = contactMapper.findById(ownerId, contactId);
        if (contact == null) {
            return check("contact", "目标联系人", "block", "联系人不存在: " + request.contactId());
        }
        if (contact.getArchivedAt() != null) {
            return check("contact", "目标联系人", "block", "联系人已归档，不能发送");
        }
        return check("contact", "目标联系人", "ok",
                "联系人有效（" + contact.getFullName() + "）");
    }

    /** 6) 抑制：退订/退信/无效/人工 → block（地址级精确匹配 + 域名级后缀匹配）。 */
    private PrecheckCheck checkSuppression(long ownerId, EmailPrecheckRequest request) {
        String email = request.to() == null ? contactEmail(ownerId, request) : request.to();
        if (email == null || email.isBlank()) {
            return check("suppression", "退订/退信抑制", "block", "收件地址为空，无法检查抑制状态");
        }
        List<String> reasons = suppressionMapper.findReasons(ownerId, email);
        if (reasons.isEmpty() && email.contains("@")) {
            String domain = email.substring(email.indexOf('@') + 1).toLowerCase(java.util.Locale.ROOT);
            reasons = suppressionMapper.findReasonsForDomain(ownerId, domain);
        }
        if (!reasons.isEmpty()) {
            return check("suppression", "退订/退信抑制", "block",
                    "收件地址已被抑制（" + String.join(", ", reasons) + "），不能发送");
        }
        return check("suppression", "退订/退信抑制", "ok", "收件地址无抑制记录");
    }

    /** 7) 未处理回复：warn（提醒先处理收件箱，不阻止发送）。 */
    private PrecheckCheck checkReplies(long ownerId, EmailPrecheckRequest request) {
        long unhandled = inboxMapper.countUnhandled(ownerId);
        if (unhandled > 0) {
            return check("replies", "收件箱未处理回复", "warn",
                    "收件箱有 " + unhandled + " 条未处理回复，建议先处理再发送");
        }
        return check("replies", "收件箱未处理回复", "ok", "收件箱无未处理回复");
    }

    /** 8) 限额：sentToday + queued ≥ dailyLimit → block。 */
    private PrecheckCheck checkLimit(long ownerId, EmailPrecheckRequest request) {
        if (request.accountId() == null) {
            return check("limit", "发送限额", "ok", "未选择账号，跳过量限额检查");
        }
        EmailAccount account = accountMapper.findById(ownerId, request.accountId());
        if (account == null) {
            return check("limit", "发送限额", "block", "邮箱账号不存在");
        }
        int projected = account.getSentToday() + account.getQueued();
        if (projected >= account.getDailyLimit()) {
            return check("limit", "发送限额", "block",
                    "今日已发 " + account.getSentToday() + " + 排队 " + account.getQueued()
                            + " ≥ 限额 " + account.getDailyLimit() + "，今日不可再发送");
        }
        return check("limit", "发送限额", "ok",
                "限额余量 " + (account.getDailyLimit() - projected) + "（限额 "
                        + account.getDailyLimit() + "）");
    }

    /** 9) 收件地址格式：非法 → block。 */
    private PrecheckCheck checkRecipient(EmailPrecheckRequest request) {
        String email = request.to();
        if (email == null || email.isBlank()) {
            return check("recipient", "收件地址", "block", "收件地址为空");
        }
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            return check("recipient", "收件地址", "block", "收件地址格式非法: " + email);
        }
        return check("recipient", "收件地址", "ok", "收件地址格式合法");
    }

    /** 联系人邮箱（suppression 检查的回退取值）。 */
    private String contactEmail(long ownerId, EmailPrecheckRequest request) {
        Long contactId = parseId(request.contactId());
        if (contactId == null) {
            return null;
        }
        Contact contact = contactMapper.findById(ownerId, contactId);
        return contact == null ? null : contact.getEmail();
    }

    /** 字符串 ID → Long（非法或空按 null 处理）。 */
    private Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private PrecheckCheck check(String key, String label, String state, String message) {
        return new PrecheckCheck(key, label, state, message);
    }
}
