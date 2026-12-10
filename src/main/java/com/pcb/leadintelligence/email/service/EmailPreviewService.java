package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.email.domain.EmailPreview;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPreviewRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPreviewResult;
import com.pcb.leadintelligence.email.mapper.EmailPreviewMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 预览服务（J13，API-10.02/10.03）：渲染变量 + 冻结不可变指纹。
 *
 * <p>指纹（Q-32/Q-33）：对规范化载荷做 SHA-256，绑定 accountId、companyId、contactId、
 * to、subject、body、templateId+templateVersion 与附件引用。任一变化（改模板、改内容、
 * 换收件账号）→ 指纹不同；send 携带 previewId 时按指纹重核，不一致即拒绝
 * （未批准/废弃审批被后端拒绝）。
 *
 * <p>预览 15 分钟过期（expires_at），到期即「废弃审批」：previewId 仍可查但发送被拒。
 */
@Service
public class EmailPreviewService {

    private static final Logger log = LoggerFactory.getLogger(EmailPreviewService.class);

    /** 预览有效期（分钟）。 */
    private static final int PREVIEW_TTL_MINUTES = 15;

    private final EmailTemplateService templateService;
    private final EmailPreviewMapper previewMapper;
    private final EmailRenderContextBuilder renderContextBuilder;

    public EmailPreviewService(EmailTemplateService templateService,
                               EmailPreviewMapper previewMapper,
                               EmailRenderContextBuilder renderContextBuilder) {
        this.templateService = templateService;
        this.previewMapper = previewMapper;
        this.renderContextBuilder = renderContextBuilder;
    }

    /**
     * 生成预览：渲染变量 → missing/unknown → 冻结指纹 → 落库（不可变载荷）。
     *
     * @param request 预览请求（模板或直传 subject/body）
     * @return 预览结果（previewId + fingerprint + expiresAt）
     */
    public EmailPreviewResult preview(long ownerId, EmailPreviewRequest request) {
        Map<String, Object> context = buildContext(ownerId, request);
        EmailTemplateService.RenderResult rendered = templateService.render(
                request.subject(), request.body(), context);
        String fingerprint = fingerprint(ownerId, request, rendered.subject(), rendered.body());
        OffsetDateTime now = OffsetDateTime.now();
        EmailPreview preview = new EmailPreview();
        preview.setOwnerId(ownerId);
        preview.setFingerprint(fingerprint);
        preview.setPayload(Json.write(Map.of(
                "accountId", request.accountId() == null ? 0 : request.accountId(),
                "companyId", request.companyId() == null ? 0 : request.companyId(),
                "contactId", request.contactId() == null ? "" : request.contactId(),
                "to", request.to() == null ? "" : request.to(),
                "subject", rendered.subject(),
                "body", rendered.body(),
                "templateId", request.templateId() == null ? 0 : request.templateId(),
                "templateVersion", templateVersion(ownerId, request.templateId()),
                "missing", rendered.missing(),
                "unknown", rendered.unknown())));
        preview.setExpiresAt(now.plusMinutes(PREVIEW_TTL_MINUTES));
        previewMapper.insert(preview);
        log.info("邮件预览已生成 owner={} previewId={} fingerprint={} missing={} unknown={}",
                ownerId, preview.getId(), fingerprint, rendered.missing(), rendered.unknown());
        return new EmailPreviewResult(
                String.valueOf(preview.getId()), fingerprint, rendered.subject(), rendered.body(),
                rendered.missing(), rendered.unknown(), context,
                request.to(), preview.getExpiresAt());
    }

    /** 组装渲染上下文：库内真实公司/联系人/发件账号取值（与受理、Worker 同一口径）。 */
    private Map<String, Object> buildContext(long ownerId, EmailPreviewRequest request) {
        return renderContextBuilder.build(ownerId, request.companyId(),
                parseId(request.contactId()), request.accountId(), request.productName());
    }

    private static Long parseId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 当前模板版本（无模板 = 0）。 */
    private int templateVersion(long ownerId, Long templateId) {
        if (templateId == null) {
            return 0;
        }
        return templateService.get(ownerId, templateId).version();
    }

    /**
     * 指纹：SHA-256(account|company|contact|to|subject|body|templateId|version)。
     * 内容/账号/模板版本任一变化即指纹不同（Q-33）。
     */
    String fingerprint(long ownerId, EmailPreviewRequest request, String subject, String body) {
        String canonical = String.join("|",
                String.valueOf(request.accountId() == null ? 0 : request.accountId()),
                String.valueOf(request.companyId() == null ? 0 : request.companyId()),
                String.valueOf(request.contactId() == null ? "" : request.contactId()),
                String.valueOf(request.to() == null ? "" : request.to()),
                subject == null ? "" : subject,
                body == null ? "" : body,
                String.valueOf(request.templateId() == null ? 0 : request.templateId()),
                String.valueOf(templateVersion(ownerId, request.templateId())));
        return sha256Hex(canonical);
    }

    /** SHA-256 → 小写 hex（64 字符，匹配 email_previews.fingerprint CHECK）。 */
    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /** JSON 小工具（payload JSONB 列以字符串承载）。 */
    private static final class Json {
        static String write(Object value) {
            try {
                return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
            } catch (Exception ex) {
                return String.valueOf(value);
            }
        }
    }
}
