package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.email.domain.EmailTemplate;
import com.pcb.leadintelligence.email.domain.EmailTemplateVersion;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateUpdateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateView;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplatesPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateCategoryCount;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateDeleteResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateHistoryEntry;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateSaveResult;
import com.pcb.leadintelligence.email.mapper.EmailTemplateMapper;
import com.pcb.leadintelligence.email.mapper.EmailTemplateVersionMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 邮件模板服务（J13，API-10.02）：模板 CRUD、不可变版本账本、变量提取与历史。
 *
 * <p>版本账本：正文/主题/名称/分类/语言任一变化 → 追加 email_template_versions 新行
 * （changed_fields 记录变更字段），email_templates.version 推进；旧版本行不可变，
 * 预览与审批快照绑定 template_id + template_version，模板改版即失效（Q-32）。
 *
 * <p>变量提取：模板正文里的 {@code {{varName}}} 占位符；渲染时未提供的变量进
 * missing，无法解析的 {@code {{...}}} 进 unknown（API-10.02 预览契约）。
 */
@Service
public class EmailTemplateService {

    private static final Logger log = LoggerFactory.getLogger(EmailTemplateService.class);

    /** 模板变量占位符：{{name}} / {{ company.name }} 等。 */
    private static final Pattern VARIABLE_PATTERN = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    private final EmailTemplateMapper templateMapper;
    private final EmailTemplateVersionMapper versionMapper;
    private final EmailSendJobMapper sendJobMapper;

    public EmailTemplateService(EmailTemplateMapper templateMapper,
                                EmailTemplateVersionMapper versionMapper,
                                EmailSendJobMapper sendJobMapper) {
        this.templateMapper = templateMapper;
        this.versionMapper = versionMapper;
        this.sendJobMapper = sendJobMapper;
    }

    /** 模板分页：records + categories 分类计数 + 全局 variables。 */
    public EmailTemplatesPage page(long ownerId, String category, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        List<EmailTemplate> rows = templateMapper.findPage(ownerId, category, size, offset);
        List<EmailTemplateView> records = rows.stream().map(this::toView).toList();
        List<TemplateCategoryCount> categories = categoryCounts(ownerId);
        List<String> variables = new ArrayList<>();
        for (EmailTemplate template : rows) {
            for (String variable : extractVariables(template.getSubject(), template.getBody())) {
                if (!variables.contains(variable)) {
                    variables.add(variable);
                }
            }
        }
        return new EmailTemplatesPage(records, templateMapper.count(ownerId, category),
                page, size, categories, variables);
    }

    /** 详情（含版本历史）。 */
    public EmailTemplateView get(long ownerId, long id) {
        return toView(requireOwned(ownerId, id));
    }

    /** 新建模板：初始版本 1（版本账本首行）。 */
    public TemplateSaveResult create(long ownerId, EmailTemplateCreateRequest request) {
        EmailTemplate template = new EmailTemplate();
        template.setOwnerId(ownerId);
        template.setTemplateName(request.templateName());
        template.setCategory(request.category() == null ? "First Outreach" : request.category());
        template.setLanguage(request.language() == null ? "zh-CN" : request.language());
        template.setSubject(request.subject());
        template.setBody(request.body());
        template.setEnabled(request.enabled() == null || request.enabled());
        template.setVersion(1);
        templateMapper.insert(template);
        appendVersion(ownerId, template, List.of("initial"));
        log.info("邮件模板已创建 owner={} id={} name={} version=1", ownerId, template.getId(),
                template.getTemplateName());
        return new TemplateSaveResult(String.valueOf(template.getId()), 1, List.of("initial"), true);
    }

    /**
     * 更新模板：contentChanged=true（正文/主题变化）→ 追加版本并推进 version。
     * 名称/分类/语言变化同样记录 changed，但只有内容变化才让旧预览/审批失效。
     */
    public TemplateSaveResult update(long ownerId, long id, EmailTemplateUpdateRequest request) {
        EmailTemplate template = requireOwned(ownerId, id);
        List<String> changed = diff(template, request);
        boolean contentChanged = changed.stream()
                .anyMatch(field -> "subject".equals(field) || "body".equals(field));
        if (!changed.isEmpty()) {
            EmailTemplate patch = new EmailTemplate();
            patch.setId(id);
            patch.setOwnerId(ownerId);
            patch.setTemplateName(request.templateName());
            patch.setCategory(request.category());
            patch.setLanguage(request.language());
            patch.setSubject(request.subject());
            patch.setBody(request.body());
            patch.setEnabled(request.enabled());
            templateMapper.updateContent(patch);
            EmailTemplate refreshed = requireOwned(ownerId, id);
            appendVersion(ownerId, refreshed, changed);
            log.info("邮件模板已更新 owner={} id={} version={} changed={}",
                    ownerId, id, refreshed.getVersion(), changed);
            return new TemplateSaveResult(String.valueOf(refreshed.getId()), refreshed.getVersion(), changed, contentChanged);
        }
        return new TemplateSaveResult(String.valueOf(template.getId()), template.getVersion(), List.of(), false);
    }

    /** 删除：被发送作业引用时改为禁用（deleted=false, disabled=true）。 */
    public TemplateDeleteResult delete(long ownerId, long id) {
        EmailTemplate template = requireOwned(ownerId, id);
        if (templateMapper.countUsage(ownerId, id) > 0) {
            templateMapper.updateEnabled(ownerId, id, false);
            log.info("模板被引用，已停用 owner={} id={}", ownerId, id);
            return new TemplateDeleteResult(false, true);
        }
        templateMapper.deleteOwned(ownerId, id);
        log.info("邮件模板已删除 owner={} id={}", ownerId, id);
        return new TemplateDeleteResult(true, false);
    }

    // ---------------------------------------------------------------------
    // 版本与变量
    // ---------------------------------------------------------------------

    /** 追加不可变版本行（changed_fields 记录本次变更字段）。 */
    private void appendVersion(long ownerId, EmailTemplate template, List<String> changedFields) {
        EmailTemplateVersion version = new EmailTemplateVersion();
        version.setTemplateId(template.getId());
        version.setVersion(template.getVersion());
        version.setSubject(template.getSubject());
        version.setBody(template.getBody());
        version.setChangedFields(Json.write(changedFields));
        version.setCreatedBy(ownerId);
        versionMapper.insert(version);
    }

    /** 提取 subject+body 中的 {{var}} 变量名（去重、保持出现顺序）。 */
    public List<String> extractVariables(String subject, String body) {
        List<String> variables = new ArrayList<>();
        Matcher matcher = VARIABLE_PATTERN.matcher(
                (subject == null ? "" : subject) + "\n" + (body == null ? "" : body));
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            if (!name.isEmpty() && !variables.contains(name)) {
                variables.add(name);
            }
        }
        return variables;
    }

    /** 渲染：{{var}} → context 值；未提供的进 missing；非 {{}} 语法进 unknown。 */
    public RenderResult render(String subject, String body, Map<String, Object> context) {
        Map<String, Object> safe = context == null ? Map.of() : context;
        List<String> missing = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        String renderedSubject = renderText(subject, safe, missing, unknown);
        String renderedBody = renderText(body, safe, missing, unknown);
        return new RenderResult(renderedSubject, renderedBody, missing, unknown);
    }

    /** 单段文本渲染：{{a.b}} 式点路径从 context 取值。 */
    private String renderText(String text, Map<String, Object> context,
                              List<String> missing, List<String> unknown) {
        if (text == null) {
            return "";
        }
        Matcher matcher = VARIABLE_PATTERN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String expression = matcher.group(1).trim();
            Object value = resolve(context, expression, missing, unknown);
            if (value == null) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(""));
            } else {
                matcher.appendReplacement(out, Matcher.quoteReplacement(String.valueOf(value)));
            }
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * 点路径解析：company.name → context.company.name。
     * 根键不在 context（如 {{typo.var}}）→ unknown（仅告警，不阻断）；
     * 根键存在但子键缺失 → missing（缺失阻断）。
     */
    private Object resolve(Map<String, Object> context, String expression,
                          List<String> missing, List<String> unknown) {
        String[] parts = expression.split("\\.");
        // 扁平键优先：context 直接提供 "contact.name" 这类点号键。
        if (context.containsKey(expression)) {
            return context.get(expression);
        }
        boolean dotted = parts.length > 1;
        if (!context.containsKey(parts[0])) {
            // 点路径根键不存在 → 疑似拼写错误，仅告警（unknown）；
            // 扁平键缺失 → 缺值阻断（missing）。
            if (dotted) {
                unknown.add("{{" + expression + "}}");
            } else {
                missing.add(expression);
            }
            return null;
        }
        Object current = context.get(parts[0]);
        for (int i = 1; i < parts.length && current instanceof Map<?, ?> node; i++) {
            current = ((Map<?, ?>) node).get(parts[i]);
        }
        if (current == null) {
            missing.add(expression);
        }
        return current;
    }

    // ---------------------------------------------------------------------
    // 内部
    // ---------------------------------------------------------------------

    /** 对比请求与当前模板，返回实际变更字段。 */
    private List<String> diff(EmailTemplate template, EmailTemplateUpdateRequest request) {
        List<String> changed = new ArrayList<>();
        if (request.templateName() != null && !request.templateName().equals(template.getTemplateName())) {
            changed.add("templateName");
        }
        if (request.category() != null && !request.category().equals(template.getCategory())) {
            changed.add("category");
        }
        if (request.language() != null && !request.language().equals(template.getLanguage())) {
            changed.add("language");
        }
        if (request.subject() != null && !request.subject().equals(template.getSubject())) {
            changed.add("subject");
        }
        if (request.body() != null && !request.body().equals(template.getBody())) {
            changed.add("body");
        }
        if (request.enabled() != null && request.enabled() != template.getEnabled()) {
            changed.add("enabled");
        }
        return changed;
    }

    /** 分类计数（六类 + 模板总数口径）。 */
    private List<TemplateCategoryCount> categoryCounts(long ownerId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String category : List.of("First Outreach", "Follow-up", "Product Introduction",
                "PCB Capability Introduction", "Quotation", "Customer Reply")) {
            counts.put(category, templateMapper.count(ownerId, category));
        }
        return counts.entrySet().stream()
                .map(entry -> new TemplateCategoryCount(entry.getKey(), entry.getValue()))
                .toList();
    }

    private EmailTemplate requireOwned(long ownerId, long id) {
        EmailTemplate template = templateMapper.findById(ownerId, id);
        if (template == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "邮件模板不存在: " + id);
        }
        return template;
    }

    /** 实体 → 视图（variables 从正文提取；history 为版本账本）。 */
    private EmailTemplateView toView(EmailTemplate template) {
        List<TemplateHistoryEntry> history = versionMapper.findHistory(template.getId()).stream()
                .map(version -> {
                    List<String> changed = Json.read(version.getChangedFields(), List.class);
                    return new TemplateHistoryEntry(
                            version.getCreatedAt(),
                            version.getVersion() == 1 ? "created" : "updated",
                            "版本 " + version.getVersion() + "：" + String.join(", ", changed),
                            changed,
                            version.getVersion(),
                            version.getSubject(),
                            version.getBody());
                })
                .toList();
        return new EmailTemplateView(
                String.valueOf(template.getId()), template.getTemplateName(), template.getCategory(),
                template.getLanguage(), template.getSubject(), template.getBody(),
                extractVariables(template.getSubject(), template.getBody()),
                template.getEnabled(), template.getUsageCount(), template.getVersion(),
                template.getCreatedAt(), template.getUpdatedAt(), history,
                List.of(), List.of());
    }

    /** 渲染结果（供预览服务使用）。 */
    public record RenderResult(String subject, String body,
                               List<String> missing, List<String> unknown) {
    }

    /** JSON 小工具（changed_fields JSONB 列以字符串承载）。 */
    private static final class Json {
        static String write(Object value) {
            try {
                return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
            } catch (Exception ex) {
                return String.valueOf(value);
            }
        }

        @SuppressWarnings("unchecked")
        static <T> T read(String json, Class<T> type) {
            if (json == null || json.isBlank()) {
                return null;
            }
            try {
                return new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, type);
            } catch (Exception ex) {
                return null;
            }
        }
    }
}
