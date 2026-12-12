package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.email.domain.EmailSuppression;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressedContactView;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionItem;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionRemoveRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionStats;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionsPage;
import com.pcb.leadintelligence.email.mapper.EmailSuppressionMapper;
import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 抑制名单服务（J15）：人工添加 / 列表 / 移除。
 *
 * <p>约束（与 VUE-CONTRACT-DIFF.md 契约一致）：
 * <ul>
 *   <li>reason 只能 MANUAL / UNSUBSCRIBED / INVALID（BOUNCED 只能来自真实 DSN，不允许人工创建）；</li>
 *   <li>UNSUBSCRIBED 必须附 ≥3 字符备注；</li>
 *   <li>同一 (owner, value, reason) 未删除行重复创建 → 409；</li>
 *   <li>移除需 evidence ≥10 字符；UNSUBSCRIBED 移除需 consentConfirmed；</li>
 *   <li>移除是软删除（removed_at），保留审计痕迹；</li>
 *   <li>添加后同步命中联系人的 email_status；移除且无其他抑制时回落 UNVERIFIED。</li>
 * </ul>
 */
@Service
public class EmailSuppressionService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private static final Set<String> REASONS = Set.of("MANUAL", "UNSUBSCRIBED", "INVALID");

    private static final Set<String> CONTACT_SYNC_REASONS =
            Set.of("UNSUBSCRIBED", "BOUNCED", "INVALID");

    private final EmailSuppressionMapper suppressionMapper;
    private final ContactMapper contactMapper;
    private final com.pcb.leadintelligence.followup.service.FollowupService followupService;

    public EmailSuppressionService(EmailSuppressionMapper suppressionMapper,
                                   ContactMapper contactMapper,
                                   com.pcb.leadintelligence.followup.service.FollowupService followupService) {
        this.suppressionMapper = suppressionMapper;
        this.contactMapper = contactMapper;
        this.followupService = followupService;
    }

    @Transactional
    public SuppressionItem create(long ownerId, SuppressionCreateRequest request) {
        String type = normalizeType(request == null ? null : request.type());
        String rawValue = request == null ? null : request.value();
        String value = normalizeValue(type, rawValue);
        String reason = normalizeReason(request == null ? null : request.reason());
        String note = request == null ? null : request.note();

        if (value == null) {
            throw badRequest(type + " 抑制值无效：" + rawValue);
        }
        if (reason == null) {
            throw badRequest("reason 无效：" + request.reason()
                    + "（BOUNCED 只能来自真实退信回执，不允许人工创建）");
        }
        if ("UNSUBSCRIBED".equals(reason)
                && (note == null || note.trim().length() < 3)) {
            throw badRequest("UNSUBSCRIBED 移除必须填写至少 3 字符的备注");
        }

        // 可选 emailId：验证联系人存在且邮箱一致
        if (request != null && request.emailId() != null) {
            Contact contact = contactMapper.selectById(request.emailId());
            if (contact == null || contact.getOwnerId() == null || contact.getOwnerId() != ownerId) {
                throw badRequest("邮箱账号不存在: " + request.emailId());
            }
            String contactEmail = contact.getEmail() == null ? "" : contact.getEmail().toLowerCase(Locale.ROOT);
            if (!contactEmail.equals(value)) {
                throw badRequest("抑制值与联系人邮箱不一致");
            }
        }

        // 重复检查（未删除行）
        EmailSuppression existing = findDuplicate(ownerId, value, reason);
        if (existing != null) {
            throw conflict("该抑制条目已存在: " + value + " (" + reason + ")");
        }

        EmailSuppression row = EmailSuppression.create(ownerId, value, reason,
                note == null || note.isBlank() ? null : note.trim(), "manual");
        suppressionMapper.insert(row);

        // 同步命中联系人状态（DB 枚举为大写 VALID/INVALID/BOUNCED/UNSUBSCRIBED）
        syncContactStatus(ownerId, type, value, reason);

        // J16 停止矩阵：抑制新增 → 停止该邮箱联系人的未终结跟进任务（回复/退订/退信停止）。
        followupService.onSuppressionCreated(ownerId, value, reason);

        return toItem(row, suppressionMapper.findSuppressedContacts(ownerId, type, value));
    }

    /**
     * J14：IMAP 同步产生的系统抑制（退订/退信），不接受人工调用。
     *
     * <p>与 {@link #create} 的区别：BOUNCED 只能由真实 DSN 产生、UNSUBSCRIBED 来自邮件正文或
     * List-Unsubscribe 头，因此这里不做「必须填备注」的人工校验，而是把来源与 message_id
     * 写进 note 供审计。重复命中同一 (email, reason) 时保持幂等（返回 false，不重复写）。
     *
     * @return true 表示本次新增了抑制行
     */
    @Transactional
    public boolean recordInboundSuppression(long ownerId, String email, String reason,
                                            String source, String note) {
        if (!"UNSUBSCRIBED".equals(reason) && !"BOUNCED".equals(reason)) {
            return false;
        }
        String value = normalizeValue("EMAIL", email);
        if (value == null) {
            return false;
        }
        if (findDuplicate(ownerId, value, reason) != null) {
            return false;
        }
        EmailSuppression row = EmailSuppression.create(ownerId, value, reason,
                note == null || note.isBlank() ? null : note.trim(), source);
        suppressionMapper.insert(row);
        syncContactStatus(ownerId, "EMAIL", value, reason);
        // J16 停止矩阵：退订/退信同样停止该邮箱联系人的未终结跟进任务。
        followupService.onSuppressionCreated(ownerId, value, reason);
        return true;
    }

    public SuppressionsPage list(long ownerId, int page, int size, String keyword, String reason) {
        if (page < 1) {
            page = 1;
        }
        if (size < 1 || size > 100) {
            size = 20;
        }
        List<EmailSuppression> rows = suppressionMapper.findPage(ownerId, keyword, reason,
                (page - 1) * size, size);
        List<SuppressionItem> items = new ArrayList<>(rows.size());
        for (EmailSuppression row : rows) {
            String type = row.getType() == null ? "EMAIL" : row.getType();
            items.add(toItem(row, suppressionMapper.findSuppressedContacts(ownerId, type,
                    row.getEmail())));
        }
        long total = suppressionMapper.countPage(ownerId, keyword, reason);
        return new SuppressionsPage(items, total, page, size, stats(ownerId));
    }

    @Transactional
    public Map<String, Object> remove(long ownerId, long id, SuppressionRemoveRequest request) {
        EmailSuppression row = suppressionMapper.findActiveById(ownerId, id);
        if (row == null) {
            throw notFound("抑制条目不存在: " + id);
        }
        if (request == null || request.evidence() == null || request.evidence().trim().length() < 10) {
            throw badRequest("移除抑制必须填写至少 10 字符的移除证据");
        }
        if ("UNSUBSCRIBED".equals(row.getReason())
                && (request.consentConfirmed() == null || !request.consentConfirmed())) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "UNSUBSCRIBED 抑制必须确认同意后才可移除（consent_confirmed_required）");
        }
        String type = row.getType() == null ? "EMAIL" : row.getType();
        suppressionMapper.softDelete(ownerId, id, request.evidence().trim());
        // 移除后回落联系人状态（无其他未删除抑制命中时）
        rollbackContactStatus(ownerId, type, row.getEmail());
        return Map.of("id", id, "removed", true);
    }

    // ---------- 内部 ----------

    private EmailSuppression findDuplicate(long ownerId, String value, String reason) {
        List<EmailSuppression> rows = suppressionMapper.findPage(ownerId, null, reason, 0, 200);
        for (EmailSuppression row : rows) {
            if (value.equals(row.getEmail()) && reason.equals(row.getReason())) {
                return row;
            }
        }
        return null;
    }

    private void syncContactStatus(long ownerId, String type, String value, String status) {
        if (!CONTACT_SYNC_REASONS.contains(status)) {
            return;
        }
        // 走 mapper 的投影查询拿 id，再逐条更新
        List<EmailSuppressionMapper.SuppressedContact> hits =
                suppressionMapper.findSuppressedContacts(ownerId, type, value);
        for (EmailSuppressionMapper.SuppressedContact hit : hits) {
            Contact contact = contactMapper.selectById(Long.valueOf(hit.id()));
            if (contact != null) {
                contactMapper.updateEmailStatus(contact.getId(), contact.getOwnerId(), status);
            }
        }
    }

    private void rollbackContactStatus(long ownerId, String type, String value) {
        List<EmailSuppressionMapper.SuppressedContact> hits =
                suppressionMapper.findSuppressedContacts(ownerId, type, value);
        for (EmailSuppressionMapper.SuppressedContact hit : hits) {
            Contact contact = contactMapper.selectById(Long.valueOf(hit.id()));
            if (contact == null) {
                continue;
            }
            boolean stillSuppressed = suppressionMapper.countForEmail(ownerId, contact.getEmail()) > 0;
            if (!stillSuppressed) {
                contactMapper.updateEmailStatus(contact.getId(), contact.getOwnerId(), "UNVERIFIED");
            }
        }
    }

    private SuppressionStats stats(long ownerId) {
        long total = suppressionMapper.countPage(ownerId, null, null);
        long removed = suppressionMapper.countRemoved(ownerId);
        Map<String, Long> byReason = new java.util.HashMap<>();
        for (EmailSuppressionMapper.ReasonCount rc : suppressionMapper.countByReason(ownerId)) {
            byReason.put(rc.reason(), rc.n());
        }
        return new SuppressionStats(total, byReason.getOrDefault("UNSUBSCRIBED", 0L),
                byReason.getOrDefault("BOUNCED", 0L), byReason.getOrDefault("INVALID", 0L),
                byReason.getOrDefault("MANUAL", 0L), removed);
    }

    private SuppressionItem toItem(EmailSuppression row,
                                   List<EmailSuppressionMapper.SuppressedContact> contacts) {
        List<SuppressedContactView> contactViews = new ArrayList<>();
        if (contacts != null) {
            for (EmailSuppressionMapper.SuppressedContact c : contacts) {
                contactViews.add(new SuppressedContactView(c.id(), c.fullName(),
                        c.companyId() == null ? null : Long.parseLong(c.companyId())));
            }
        }
        return new SuppressionItem(String.valueOf(row.getId()), row.getType(), row.getEmail(), row.getReason(),
                row.getNote(), row.getSource(),
                row.getCreatedAt() == null ? null : row.getCreatedAt().format(ISO),
                row.getRemovedAt() == null ? null : row.getRemovedAt().format(ISO),
                row.getRemovedBy(), contactViews);
    }

    private String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            return "EMAIL";
        }
        String upper = type.trim().toUpperCase(Locale.ROOT);
        if (!"EMAIL".equals(upper) && !"DOMAIN".equals(upper)) {
            throw badRequest("type 无效：" + type);
        }
        return upper;
    }

    private String normalizeValue(String type, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if ("DOMAIN".equals(type)) {
            String domain = trimmed.startsWith("@") ? trimmed.substring(1) : trimmed;
            domain = domain.toLowerCase(Locale.ROOT);
            return domain.contains(".") ? domain : null;
        }
        String email = trimmed.toLowerCase(Locale.ROOT);
        return email.matches("[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}") ? email : null;
    }

    private String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String upper = reason.trim().toUpperCase(Locale.ROOT);
        return REASONS.contains(upper) ? upper : null;
    }

    private com.pcb.leadintelligence.platform.error.BusinessException badRequest(String message) {
        return new com.pcb.leadintelligence.platform.error.BusinessException(
                com.pcb.leadintelligence.platform.error.ErrorKey.MALFORMED_REQUEST, message);
    }

    private com.pcb.leadintelligence.platform.error.BusinessException conflict(String message) {
        return new com.pcb.leadintelligence.platform.error.BusinessException(
                com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT, message);
    }

    private com.pcb.leadintelligence.platform.error.BusinessException notFound(String message) {
        return new com.pcb.leadintelligence.platform.error.BusinessException(
                com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, message);
    }
}
