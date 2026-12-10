package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.domain.EmailApproval;
import com.pcb.leadintelligence.email.domain.EmailCampaign;
import com.pcb.leadintelligence.email.domain.EmailCampaignTarget;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import com.pcb.leadintelligence.email.domain.EmailTemplate;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignAccountLimit;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignActionResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignCheckResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignCheckRow;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignDetailView;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignStats;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignTargetRef;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignTargetView;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignView;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignsPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPrecheckRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSendRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckResult;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailApprovalMapper;
import com.pcb.leadintelligence.email.mapper.EmailCampaignMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.email.mapper.EmailTemplateMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Campaign 批次服务（J15，EMAIL-FLOW §4：逐收件人审批）。
 *
 * <h2>受理流程（submit，即 save(approve=true)）</h2>
 * <ol>
 *   <li>DRAFT → SCHEDULED/RUNNING（approvedAt/approvedBy 落库）；</li>
 *   <li>逐收件人预检（每个收件人独立 EmailPrecheckService）：blocking → target BLOCKED
 *       + 原因（不得整批失败）；通过 → 入队发送作业（campaign_id 关联 + 稳定
 *       Message-ID + 逐人幂等键），target QUEUED + sendJobId；</li>
 *   <li>targetCount/sentCount/blockedCount 落库。</li>
 * </ol>
 */
@Service
public class EmailCampaignService {

    private static final Logger log = LoggerFactory.getLogger(EmailCampaignService.class);

    private static final int MAX_TARGETS = 200;

    private final EmailCampaignMapper campaignMapper;
    private final EmailSendJobMapper sendJobMapper;
    private final EmailTemplateMapper templateMapper;
    private final EmailAccountMapper accountMapper;
    private final EmailApprovalMapper approvalMapper;
    private final CompanyMapper companyMapper;
    private final ContactMapper contactMapper;
    private final EmailPrecheckService precheckService;
    private final EmailTemplateService templateService;
    private final EmailSendService sendService;
    private final EmailRenderContextBuilder renderContextBuilder;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailCampaignService(EmailCampaignMapper campaignMapper,
                                EmailSendJobMapper sendJobMapper,
                                EmailTemplateMapper templateMapper,
                                EmailAccountMapper accountMapper,
                                EmailApprovalMapper approvalMapper,
                                CompanyMapper companyMapper,
                                ContactMapper contactMapper,
                                EmailPrecheckService precheckService,
                                EmailTemplateService templateService,
                                EmailSendService sendService,
                                EmailRenderContextBuilder renderContextBuilder,
                                 AuthenticatedOwner authenticatedOwner) {
        this.campaignMapper = campaignMapper;
        this.sendJobMapper = sendJobMapper;
        this.templateMapper = templateMapper;
        this.accountMapper = accountMapper;
        this.approvalMapper = approvalMapper;
        this.companyMapper = companyMapper;
        this.contactMapper = contactMapper;
        this.precheckService = precheckService;
        this.templateService = templateService;
        this.sendService = sendService;
        this.renderContextBuilder = renderContextBuilder;
        this.authenticatedOwner = authenticatedOwner;
    }

    /** 逐收件人渲染上下文（与预览、预检同一口径：库内真实公司/联系人取值）。 */
    private Map<String, Object> renderContext(long ownerId, EmailCampaign campaign,
                                              EmailCampaignTarget target) {
        return renderContextBuilder.build(ownerId, target.getCompanyId(), target.getContactId(),
                campaign.getAccountId(), null);
    }

    /** 保存草稿（DRAFT）。targets 非空时同步 PENDING 目标（草稿可反复编辑）。 */
    @Transactional
    public CampaignView createOrUpdateDraft(long ownerId, String name, Long templateId,
                                             Long accountId, List<CampaignTargetRef> targets,
                                             OffsetDateTime scheduleAt, long draftId) {
        EmailCampaign campaign;
        if (draftId > 0) {
            campaign = campaignMapper.findById(ownerId, draftId);
            if (campaign == null) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "草稿不存在");
            }
            if (!"DRAFT".equals(campaign.getStatus())) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                        "仅 DRAFT 草稿可编辑（当前 " + campaign.getStatus() + "）");
            }
            campaignMapper.updateDraft(ownerId, draftId, name, templateId, accountId, scheduleAt);
            campaign = campaignMapper.findById(ownerId, draftId);
        } else {
            campaign = new EmailCampaign();
            campaign.setId(nextId());
            campaign.setOwnerId(ownerId);
            campaign.setName(name);
            campaign.setTemplateId(templateId);
            campaign.setAccountId(accountId);
            campaign.setStatus("DRAFT");
            campaign.setScheduleAt(scheduleAt);
            campaign.setTargetCount(0);
            campaign.setSentCount(0);
            campaign.setBlockedCount(0);
            campaignMapper.insert(campaign);
        }
        if (targets != null && !targets.isEmpty()) {
            if (targets.size() > MAX_TARGETS) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                        "Campaign 收件人上限 " + MAX_TARGETS);
            }
            // 草稿阶段目标可反复编辑：旧的 PENDING 目标标 SKIPPED（终态不动）。
            for (EmailCampaignTarget existing : campaignMapper.findTargets(ownerId, campaign.getId())) {
                if ("PENDING".equals(existing.getStatus())) {
                    campaignMapper.updateTarget(ownerId, existing.getId(), "SKIPPED",
                            "草稿重编辑移除", null);
                }
            }
            for (int i = 0; i < targets.size(); i++) {
                CampaignTargetRef ref = targets.get(i);
                // contact_id NOT NULL：缺联系人的目标会在 INSERT 时炸成 500。
                // 受理前显式拒绝，错误可读、可审计（Q-09 同键重放与异常恢复不重复发送）。
                if (ref.contactId() == null || ref.contactId().isBlank()) {
                    throw new com.pcb.leadintelligence.platform.error.BusinessException(
                            com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                            "targets[" + i + "] 缺少 contactId：每家公司必须指定一位收件联系人");
                }
            }
            for (CampaignTargetRef ref : targets) {
                EmailCampaignTarget target = new EmailCampaignTarget();
                target.setId(nextId());
                target.setOwnerId(ownerId);
                target.setCampaignId(campaign.getId());
                target.setCompanyId(ref.companyId());
                target.setContactId(ref.contactId() == null ? null
                        : Long.parseLong(ref.contactId()));
                target.setEmail(resolveEmail(ownerId, ref));
                target.setStatus("PENDING");
                campaignMapper.insertTarget(target);
            }
            campaign.setTargetCount((int) campaignMapper.findTargets(ownerId, campaign.getId()).stream()
                    .filter(t -> "PENDING".equals(t.getStatus())).count());
            campaignMapper.updateStatus(ownerId, campaign.getId(), "DRAFT");
        }
        return toView(campaignMapper.findById(ownerId, campaign.getId()));
    }

    /** 新建并受理（approve=true 一步到位：草稿落库后立即逐人审批并入队）。 */
    @Transactional
    public CampaignView createAndSubmit(long ownerId, String name, Long templateId,
                                        Long accountId, List<CampaignTargetRef> targets,
                                        OffsetDateTime scheduleAt, long approverId) {
        CampaignView draft = createOrUpdateDraft(ownerId, name, templateId, accountId,
                targets, scheduleAt, 0);
        return submit(ownerId, Long.parseLong(draft.id()), true, approverId);
    }

    /** 逐收件人预检聚合（check 接口：无副作用，Chrome 呈现每人的 block/warn）。 */
    @Transactional(readOnly = true)
    public CampaignCheckResult check(long ownerId, Long templateId, Long accountId,
                                     List<CampaignTargetRef> targets) {
        EmailTemplate template = templateId == null ? null
                : templateMapper.findById(ownerId, templateId);
        String subject = template == null ? "" : template.getSubject();
        String body = template == null ? "" : template.getBody();
        List<CampaignCheckRow> rows = new ArrayList<>();
        int sendable = 0;
        int blocked = 0;
        int warnings = 0;
        for (CampaignTargetRef ref : targets) {
            String email = resolveEmail(ownerId, ref);
            // 与 submit 同口径：先用该收件人的上下文渲染，再用渲染后的正文预检，
            // 否则 variables 项会对每个目标误报「未提供取值」。
            String rowSubject = subject;
            String rowBody = body;
            if (template != null) {
                EmailTemplateService.RenderResult rendered = templateService.render(
                        template.getSubject(), template.getBody(),
                        renderContextBuilder.build(ownerId, ref.companyId(),
                                ref.contactId() == null ? null : Long.parseLong(ref.contactId()),
                                accountId, null));
                rowSubject = rendered.subject();
                rowBody = rendered.body();
            }
            PrecheckResult result = precheckService.precheck(ownerId, new EmailPrecheckRequest(
                    accountId, templateId, rowSubject, rowBody, ref.companyId(), ref.contactId(),
                    email));
            List<String> blockKeys = result.blocking().stream().map(c -> c.key()).toList();
            List<String> warnKeys = result.warnings().stream().map(c -> c.key()).toList();
            if (!blockKeys.isEmpty()) {
                blocked++;
            } else {
                sendable++;
            }
            if (!warnKeys.isEmpty()) {
                warnings++;
            }
            rows.add(new CampaignCheckRow(ref.companyId(), ref.contactId(),
                    companyName(ownerId, ref.companyId()), email, blockKeys.isEmpty(),
                    blockKeys, warnKeys, rowSubject, rowBody));
        }
        EmailAccount account = accountId == null ? null : accountMapper.findById(ownerId, accountId);
        CampaignAccountLimit accountLimit = account == null || account.getDailyLimit() == null
                        || account.getDailyLimit() <= 0
                ? new CampaignAccountLimit("", 0, 0, 0)
                : limitSummary(ownerId, account, sendable);
        return new CampaignCheckResult(rows, sendable, blocked, warnings, accountLimit);
    }

    /** 限额摘要（前端确认页 daysNeeded 卡）：与 mock 同口径 max(1, ceil((sendable + sentToday) / limit))。 */
    private CampaignAccountLimit limitSummary(long ownerId, EmailAccount account, int sendable) {
        int limit = account.getDailyLimit();
        long sentToday = accountMapper.countAcceptedToday(ownerId, account.getId());
        int sentClipped = (int) Math.min(sentToday, Integer.MAX_VALUE);
        int daysNeeded = (int) Math.max(1, Math.ceil((double) (sendable + sentClipped) / limit));
        return new CampaignAccountLimit(account.getEmailAddress(), limit, sentClipped, daysNeeded);
    }

    /**
     * 受理并逐人审批（approve=true）：草稿 → SCHEDULED/RUNNING，
     * 逐收件人预检 + 入队；拦截的标 BLOCKED（不得整批失败）。
     */
    @Transactional
    public CampaignView submit(long ownerId, long campaignId, boolean approve,
                               long approverId) {
        EmailCampaign campaign = campaignMapper.findById(ownerId, campaignId);
        if (campaign == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "Campaign 不存在");
        }
        if (!"DRAFT".equals(campaign.getStatus())) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                    "仅 DRAFT Campaign 可受理（当前 " + campaign.getStatus() + "）");
        }
        List<EmailCampaignTarget> existing = campaignMapper.findTargets(ownerId, campaignId);
        if (existing.isEmpty()) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "Campaign 无收件人目标，请先保存目标");
        }

        int queued = 0;
        int blocked = 0;
        // 模板渲染（逐人上下文）：Campaign 只保存模板引用，实际 subject/body 在受理时
        // 逐收件人渲染后固化到发送作业（作业 subject/body 为 NOT NULL，且发信内容
        // 必须与审批快照一致，不能留空由 Worker 再取）。
        EmailTemplate template = campaign.getTemplateId() == null ? null
                : templateMapper.findById(ownerId, campaign.getTemplateId());
        for (EmailCampaignTarget target : existing) {
            if (template == null) {
                campaignMapper.updateTarget(ownerId, target.getId(), "BLOCKED",
                        "template: 未选择邮件模板，无法渲染发送内容", null);
                blocked++;
                continue;
            }
            // 顺序很关键：先渲染出该收件人的真实 subject/body，再用**渲染后的正文**预检。
            // 若像早期实现那样把 subject/body 传 null 去预检，variables 检查会对每个人
            // 报「未提供取值」，导致整批被误判 BLOCKED。
            EmailTemplateService.RenderResult rendered = templateService.render(
                    template.getSubject(), template.getBody(), renderContext(ownerId, campaign, target));
            if (!rendered.missing().isEmpty()) {
                campaignMapper.updateTarget(ownerId, target.getId(), "BLOCKED",
                        "variables: 以下变量未提供取值: " + String.join(", ", rendered.missing()), null);
                blocked++;
                continue;
            }
            PrecheckResult result = precheckService.precheck(ownerId, new EmailPrecheckRequest(
                    campaign.getAccountId(), campaign.getTemplateId(),
                    rendered.subject(), rendered.body(),
                    target.getCompanyId(),
                    target.getContactId() == null ? null : String.valueOf(target.getContactId()),
                    target.getEmail()));
            if (!result.blocking().isEmpty()) {
                String reason = result.blocking().get(0).key() + ": "
                        + result.blocking().get(0).message();
                campaignMapper.updateTarget(ownerId, target.getId(), "BLOCKED", reason, null);
                blocked++;
                continue;
            }
            // 通过：入队发送作业（campaign_id 关联 + 稳定 Message-ID + 逐人幂等键）。
            EmailSendRequest request = new EmailSendRequest(
                    campaign.getAccountId(), target.getCompanyId(),
                    target.getContactId() == null ? null : String.valueOf(target.getContactId()),
                    target.getEmail(), rendered.subject(), rendered.body(), campaign.getTemplateId(),
                    approve, false, null,
                    campaign.getScheduleAt(), null, null,
                    "campaign:" + campaignId + ":" + target.getId(), null);
            sendService.send(ownerId, authenticatedOwner, request);
            EmailSendJob job = sendJobMapper.findByIdempotencyKey(ownerId,
                    "campaign:" + campaignId + ":" + target.getId());
            if (job != null) {
                // 作业先落库（send 内部），随后补 campaign_id 关联。
                campaignMapper.linkCampaign(ownerId, job.getId(), campaignId);
            }
            campaignMapper.updateTarget(ownerId, target.getId(), "QUEUED", null,
                    job == null ? null : job.getId());
            queued++;
        }

        String status = campaign.getScheduleAt() == null
                ? "RUNNING"
                : (campaign.getScheduleAt().isAfter(OffsetDateTime.now())
                        ? "SCHEDULED" : "RUNNING");
        campaignMapper.updateApproval(ownerId, campaignId, status,
                OffsetDateTime.now(), approverId);
        campaignMapper.updateStatus(ownerId, campaignId, status);
        log.info("Campaign 受理完成 owner={} campaignId={} queued={} blocked={}",
                ownerId, campaignId, queued, blocked);
        return toView(campaignMapper.findById(ownerId, campaignId));
    }

    /** Campaign 分页（列表页）。 */
    @Transactional(readOnly = true)
    public CampaignsPage page(long ownerId, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        List<EmailCampaign> rows = campaignMapper.findPage(ownerId, size, offset);
        List<CampaignView> records = rows.stream().map(this::toView).toList();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (EmailCampaignMapper.StatusCount row : campaignMapper.countByStatusForOwner(ownerId)) {
            byStatus.put(row.status().toUpperCase(), row.count());
        }
        CampaignStats stats = new CampaignStats(
                byStatus.values().stream().mapToLong(Long::longValue).sum(),
                byStatus.getOrDefault("DRAFT", 0L),
                byStatus.getOrDefault("SCHEDULED", 0L),
                byStatus.getOrDefault("RUNNING", 0L),
                byStatus.getOrDefault("COMPLETED", 0L),
                byStatus.getOrDefault("PAUSED", 0L),
                byStatus.getOrDefault("CANCELLED", 0L));
        return new CampaignsPage(records, campaignMapper.count(ownerId), page, size, stats);
    }

    /** Campaign 详情（逐收件人状态）。 */
    @Transactional(readOnly = true)
    public CampaignDetailView detail(long ownerId, long campaignId) {
        EmailCampaign campaign = campaignMapper.findById(ownerId, campaignId);
        if (campaign == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "Campaign 不存在");
        }
        return new CampaignDetailView(toView(campaign), targetsView(ownerId, campaignId));
    }

    /**
     * 取消 Campaign（未开始的 target → CANCELLED，作业随 cancel 联动）。
     *
     * <p>可取消范围与原型一致：QUEUED 与 PAUSED 的收件人；已 ACCEPTED/FAILED/UNKNOWN
     * 的收件人是既成事实，不能回退；BLOCKED/CANCELLED/SKIPPED 保持原状。
     */
    @Transactional
    public CampaignActionResult cancel(long ownerId, long campaignId) {
        EmailCampaign campaign = campaignMapper.findById(ownerId, campaignId);
        if (campaign == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "Campaign 不存在");
        }
        if ("CANCELLED".equals(campaign.getStatus()) || "COMPLETED".equals(campaign.getStatus())) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                    "Campaign 已终态（" + campaign.getStatus() + "），不可取消");
        }
        int cancelledJobs = 0;
        for (EmailCampaignTarget t : campaignMapper.findTargets(ownerId, campaignId)) {
            if ("QUEUED".equals(t.getStatus()) || "PAUSED".equals(t.getStatus())) {
                campaignMapper.updateTarget(ownerId, t.getId(), "CANCELLED", null, null);
                if (t.getSendJobId() != null
                        && sendJobMapper.markCancelled(ownerId, t.getSendJobId()) > 0) {
                    cancelledJobs++;
                }
            }
        }
        campaignMapper.updateStatus(ownerId, campaignId, "CANCELLED");
        log.info("Campaign 已取消 owner={} campaignId={} cancelledJobs={}",
                ownerId, campaignId, cancelledJobs);
        return CampaignActionResult.of(detailView(ownerId, campaignId), 0, 0, cancelledJobs);
    }

    /**
     * 暂停 Campaign：QUEUED 收件人的作业置 PAUSED，target 同步标 PAUSED。
     *
     * <p>target 与作业状态必须一致（前端抽屉直接呈现 target.status）：早期实现把
     * target 标 SKIPPED，运维无法区分「被暂停」与「被跳过」。
     */
    @Transactional
    public CampaignActionResult pause(long ownerId, long campaignId) {
        EmailCampaign campaign = requireCampaign(ownerId, campaignId);
        if (!"RUNNING".equals(campaign.getStatus()) && !"SCHEDULED".equals(campaign.getStatus())) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                    "仅 RUNNING/SCHEDULED Campaign 可暂停（当前 " + campaign.getStatus() + "）");
        }
        int pausedJobs = 0;
        for (EmailCampaignTarget t : campaignMapper.findTargets(ownerId, campaignId)) {
            if ("QUEUED".equals(t.getStatus()) && t.getSendJobId() != null
                    && sendJobMapper.pauseJob(ownerId, t.getSendJobId()) > 0) {
                campaignMapper.updateTarget(ownerId, t.getId(), "PAUSED", null, null);
                pausedJobs++;
            }
        }
        campaignMapper.updateStatus(ownerId, campaignId, "PAUSED");
        log.info("Campaign 已暂停 owner={} campaignId={} pausedJobs={}",
                ownerId, campaignId, pausedJobs);
        return CampaignActionResult.of(detailView(ownerId, campaignId), pausedJobs, 0, 0);
    }

    /**
     * 恢复 Campaign：逐收件人**重跑**预检（除限额外的全部停止条件），
     * 通过者作业回 QUEUED、target 回 QUEUED；被拦截者终态 BLOCKED 并保留原因。
     *
     * <p>为什么恢复要重校验：暂停期间抑制名单、公司/联系人归档、账号授权、
     * 审批快照都可能变化。不重校验就恢复，等于绕过「发信前双重校验」。
     */
    @Transactional
    public CampaignActionResult resume(long ownerId, long campaignId) {
        EmailCampaign campaign = requireCampaign(ownerId, campaignId);
        if (!"PAUSED".equals(campaign.getStatus())) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                    "仅 PAUSED Campaign 可恢复（当前 " + campaign.getStatus() + "）");
        }
        int requeued = 0;
        int blocked = 0;
        for (EmailCampaignTarget t : campaignMapper.findTargets(ownerId, campaignId)) {
            if (!"PAUSED".equals(t.getStatus()) || t.getSendJobId() == null) {
                continue;
            }
            EmailSendJob job = sendJobMapper.findById(ownerId, t.getSendJobId());
            if (job == null) {
                campaignMapper.updateTarget(ownerId, t.getId(), "BLOCKED",
                        "send_job: 发送作业不存在，无法恢复", null);
                blocked++;
                continue;
            }
            String reason = recheckForResume(job);
            if (reason != null) {
                sendJobMapper.blockPausedJob(ownerId, job.getId(), "恢复时拦截: " + reason);
                campaignMapper.blockPausedTarget(ownerId, t.getId(), reason);
                blocked++;
                continue;
            }
            sendJobMapper.resumeJob(ownerId, job.getId());
            campaignMapper.updateTarget(ownerId, t.getId(), "QUEUED", null, null);
            requeued++;
        }
        String status = requeued > 0 ? "RUNNING" : "COMPLETED";
        campaignMapper.updateStatus(ownerId, campaignId, status);
        log.info("Campaign 已恢复 owner={} campaignId={} requeued={} blocked={}",
                ownerId, campaignId, requeued, blocked);
        return CampaignActionResult.ofResume(detailView(ownerId, campaignId), requeued, blocked);
    }

    /** 动作后回填视图（避免动作响应与随后 reload 不一致）。 */
    private CampaignView detailView(long ownerId, long campaignId) {
        return toView(requireCampaign(ownerId, campaignId));
    }

    /**
     * 恢复时的逐人重校验：审批快照 + 预检（排除 limit：暂停的作业本就不该占限额，
     * 且恢复瞬间的限额由 Worker 发信前再判一次）。
     *
     * @return 拦截原因；null = 可恢复
     */
    private String recheckForResume(EmailSendJob job) {
        long ownerId = job.getOwnerId();
        EmailApproval approval = approvalMapper.findById(ownerId, job.getApprovalId());
        if (approval == null) {
            return "approval_missing";
        }
        if (approval.getExpiresAt() != null
                && approval.getExpiresAt().isBefore(OffsetDateTime.now())) {
            return "approval_expired";
        }
        PrecheckResult result = precheckService.precheck(ownerId, new EmailPrecheckRequest(
                job.getAccountId(), job.getTemplateId(), job.getSubject(), job.getBody(),
                job.getCompanyId(),
                job.getContactId() == null ? null : String.valueOf(job.getContactId()),
                job.getToEmail()));
        return result.blocking().stream()
                .filter(c -> !"limit".equals(c.key()))
                .findFirst()
                .map(c -> c.key() + ": " + c.message())
                .orElse(null);
    }

    private EmailCampaign requireCampaign(long ownerId, long campaignId) {
        EmailCampaign campaign = campaignMapper.findById(ownerId, campaignId);
        if (campaign == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "Campaign 不存在");
        }
        return campaign;
    }

    private List<CampaignTargetView> targetsView(long ownerId, long campaignId) {
        List<CampaignTargetView> views = new ArrayList<>();
        for (EmailCampaignTarget t : campaignMapper.findTargets(ownerId, campaignId)) {
            views.add(new CampaignTargetView(t.getCompanyId(),
                    companyName(ownerId, t.getCompanyId()),
                    t.getContactId() == null ? null : String.valueOf(t.getContactId()),
                    contactName(ownerId, t.getContactId()), t.getEmail(), t.getStatus(),
                    t.getSendJobId() == null ? null : String.valueOf(t.getSendJobId()),
                    "BLOCKED".equals(t.getStatus()) ? t.getBlockedReason() : null));
        }
        return views;
    }

    private String companyName(long ownerId, long companyId) {
        Company company = companyMapper.findById(ownerId, companyId);
        return company == null ? null : company.getCompanyName();
    }

    private String contactName(long ownerId, Long contactId) {
        if (contactId == null) {
            return null;
        }
        Contact contact = contactMapper.findById(ownerId, contactId);
        return contact == null ? null : contact.getFullName();
    }

    private String resolveEmail(long ownerId, CampaignTargetRef ref) {
        if (ref.contactId() != null) {
            Contact contact = contactMapper.findById(ownerId, Long.parseLong(ref.contactId()));
            if (contact != null && contact.getEmail() != null && !contact.getEmail().isBlank()) {
                return contact.getEmail();
            }
        }
        Company company = companyMapper.findById(ownerId, ref.companyId());
        return company == null ? "" : company.getEmail();
    }

    private CampaignView toView(EmailCampaign campaign) {
        Map<String, Long> byTargetStatus = new LinkedHashMap<>();
        for (EmailCampaignMapper.StatusCount row : campaignMapper.countTargetsByStatus(
                campaign.getOwnerId(), campaign.getId())) {
            byTargetStatus.put(row.status(), row.count());
        }
        // 与原型 campView 对齐：sentCount = ACCEPTED+FAILED+UNKNOWN（已尝试投递的收件人），
        // replyRate = replies / ACCEPTED（分母是「确实送出去的信」，失败/未知不该稀释回复率）。
        long accepted = byTargetStatus.getOrDefault("ACCEPTED", 0L);
        long failed = byTargetStatus.getOrDefault("FAILED", 0L);
        long unknown = byTargetStatus.getOrDefault("UNKNOWN", 0L);
        long sent = accepted + failed + unknown;
        long replies = byTargetStatus.getOrDefault("REPLIED", 0L);
        double replyRate = accepted == 0 ? 0.0 : (double) replies / accepted * 100.0;
        long targetLeads = campaign.getTargetCount() == null ? 0 : campaign.getTargetCount();
        String templateName = null;
        String accountName = null;
        String accountEmail = null;
        if (campaign.getTemplateId() != null) {
            EmailTemplate template = templateMapper.findById(campaign.getOwnerId(), campaign.getTemplateId());
            templateName = template == null ? null : template.getTemplateName();
        }
        if (campaign.getAccountId() != null) {
            EmailAccount account = accountMapper.findById(campaign.getOwnerId(), campaign.getAccountId());
            accountName = account == null ? null : account.getAccountName();
            accountEmail = account == null ? null : account.getEmailAddress();
        }
        return new CampaignView(
                String.valueOf(campaign.getId()), campaign.getName(), (int) targetLeads,
                campaign.getTemplateId(), templateName, campaign.getAccountId(),
                accountName, accountEmail,
                (int) sent, (int) replies, replyRate,
                campaign.getStatus(), campaign.getScheduleAt(), campaign.getCreatedAt(),
                (int) accepted, (int) failed, (int) unknown,
                byTargetStatus.getOrDefault("BLOCKED", 0L).intValue(),
                byTargetStatus.getOrDefault("QUEUED", 0L).intValue(),
                byTargetStatus.getOrDefault("PAUSED", 0L).intValue(),
                byTargetStatus.getOrDefault("CANCELLED", 0L).intValue(),
                (int) replies, campaign.getApprovedAt(), campaign.getApprovedAt(), null, null,
                campaign.getApprovedBy());
    }

    /** BIGINT id 生成（无 DB 默认，沿用项目既有 UUID-long 惯例）。 */
    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
