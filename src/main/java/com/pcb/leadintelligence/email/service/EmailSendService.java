package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.domain.EmailApproval;
import com.pcb.leadintelligence.email.domain.EmailPreview;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPrecheckRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPreviewRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSendRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSendResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckCheck;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobEvent;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobStats;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobView;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobsPage;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailApprovalMapper;
import com.pcb.leadintelligence.email.mapper.EmailPreviewMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发送服务（J13，API-10.03）：人工批准 → 不可变审批快照 → 幂等受理 QUEUED 作业。
 *
 * <p>受理规则（EMAIL-FLOW §3，Q-33）：
 * <ol>
 *   <li>{@code approved} 必须显式为 true，否则 422 VALIDATION_FAILED（字段错误，
 *       Chrome 呈现「必须人工批准」）；</li>
 *   <li>携带 previewId 时按指纹重核：预览过期（废弃审批）或内容/账号/模板版本变化
 *       → 指纹不一致 → 409 STATE_CONFLICT，要求重新预览并批准；</li>
 *   <li>预检 blocking 非空 → 422 VALIDATION_FAILED，details.fieldErrors 按检查项
 *       key 呈现字段错误；</li>
 *   <li>同 idempotencyKey 重试 → 返回同一作业（replayed=true），绝不重复受理。</li>
 * </ol>
 *
 * <p>审批快照（email_approvals）不可变：记录批准人、完整载荷与指纹；作业引用它，
 * worker 按指纹重核实际内容与快照一致（J16 消费）。
 */
@Service
public class EmailSendService {

    private static final Logger log = LoggerFactory.getLogger(EmailSendService.class);

    /** 审批快照有效期（与预览 TTL 对齐）。 */
    private static final int APPROVAL_TTL_MINUTES = 15;

    private final EmailAccountMapper accountMapper;
    private final EmailApprovalMapper approvalMapper;
    private final EmailPreviewMapper previewMapper;
    private final EmailSendJobMapper sendJobMapper;
    private final EmailPreviewService previewService;
    private final EmailPrecheckService precheckService;
    private final OutboxWriter outboxWriter;

    public EmailSendService(EmailAccountMapper accountMapper,
                            EmailApprovalMapper approvalMapper,
                            EmailPreviewMapper previewMapper,
                            EmailSendJobMapper sendJobMapper,
                            EmailPreviewService previewService,
                            EmailPrecheckService precheckService,
                            OutboxWriter outboxWriter) {
        this.accountMapper = accountMapper;
        this.approvalMapper = approvalMapper;
        this.previewMapper = previewMapper;
        this.sendJobMapper = sendJobMapper;
        this.previewService = previewService;
        this.precheckService = precheckService;
        this.outboxWriter = outboxWriter;
    }

    /**
     * 受理发送（人工批准）。事务内：审批快照 + 作业 + Outbox 事件同提交。
     *
     * @return 作业视图；replayed=true 表示同幂等键重放
     */
    @Transactional
    public EmailSendResult send(long ownerId, AuthenticatedOwner approver, EmailSendRequest request) {
        // 1) 人工批准必须显式为 true（字段错误 → Chrome 呈现）。
        if (!request.approved()) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "发送必须人工批准：approved 必须为 true",
                    com.pcb.leadintelligence.platform.web.ErrorDetails.of(
                            "VALIDATION_FAILED",
                            java.util.List.of(new com.pcb.leadintelligence.platform.error.FieldErrorItem(
                                    "approved", "VALIDATION_FAILED", "人工批准后才能发送"))));
        }
        EmailAccount account = requireAccount(ownerId, request.accountId());

        // 2) 指纹重核：携带 previewId 时必须与当前内容一致且未过期。
        String fingerprint;
        EmailPreview preview = null;
        if (request.previewId() != null) {
            preview = previewMapper.findById(ownerId, request.previewId());
            if (preview == null) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "预览不存在或已删除，请重新预览");
            }
            if (preview.getExpiresAt() != null && preview.getExpiresAt().isBefore(OffsetDateTime.now())) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                        "预览已过期（废弃审批），请重新预览并批准");
            }
            EmailPreviewRequest recheck = new EmailPreviewRequest(
                    request.templateId(), null, null, request.companyId(), request.contactId(),
                    request.accountId(), null, request.to());
            String current = previewService.fingerprint(ownerId, recheck, request.subject(), request.body());
            if (!current.equals(preview.getFingerprint())) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                        "预览指纹不一致：内容、收件账号或模板版本已变化，请重新预览并批准");
            }
            fingerprint = preview.getFingerprint();
        } else {
            EmailPreviewRequest recheck = new EmailPreviewRequest(
                    request.templateId(), null, null, request.companyId(), request.contactId(),
                    request.accountId(), null, request.to());
            fingerprint = previewService.fingerprint(ownerId, recheck, request.subject(), request.body());
        }

        // 3) 幂等：同键已受理 → 直接返回同一作业。
        EmailSendJob existing = sendJobMapper.findByIdempotencyKey(ownerId,
                request.idempotencyKey() == null ? "" : request.idempotencyKey());
        if (existing != null) {
            log.info("发送幂等重放 owner={} jobId={} key={}", ownerId, existing.getId(),
                    existing.getIdempotencyKey());
            return new EmailSendResult(toView(existing, null), true);
        }

        // 4) 逐目标预检：blocking 非空 → 拒绝（字段错误按检查项 key 呈现）。
        PrecheckResult precheck = precheckService.precheck(ownerId, new EmailPrecheckRequest(
                request.accountId(), request.templateId(), request.subject(), request.body(),
                request.companyId(), request.contactId(), request.to()));
        if (!precheck.blocking().isEmpty()) {
            List<com.pcb.leadintelligence.platform.error.FieldErrorItem> fieldErrors = precheck.blocking().stream()
                    .map(check -> new com.pcb.leadintelligence.platform.error.FieldErrorItem(
                            check.key(), "VALIDATION_FAILED", check.message()))
                    .toList();
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "预检阻断项未通过，不能发送: " + precheck.blocking().get(0).key(),
                    com.pcb.leadintelligence.platform.web.ErrorDetails.of("VALIDATION_FAILED", fieldErrors));
        }

        // 5) 不可变审批快照（批准人 + 完整载荷 + 指纹）。
        EmailApproval approval = new EmailApproval();
        approval.setOwnerId(ownerId);
        approval.setPreviewId(request.previewId());
        approval.setApproverId(approver.requireOwnerId());
        approval.setFingerprint(fingerprint);
        approval.setSnapshot(Json.write(Map.of(
                "accountId", request.accountId(),
                "companyId", request.companyId(),
                "contactId", request.contactId() == null ? "" : request.contactId(),
                "to", request.to() == null ? "" : request.to(),
                "subject", request.subject() == null ? "" : request.subject(),
                "body", request.body() == null ? "" : request.body(),
                "templateId", request.templateId() == null ? 0 : request.templateId(),
                "checks", Json.write(precheck),
                "approvedAt", OffsetDateTime.now().toString())));
        approval.setExpiresAt(OffsetDateTime.now().plusMinutes(APPROVAL_TTL_MINUTES));
        approvalMapper.insert(approval);

        // 6) 作业（QUEUED + checks 快照 + idempotency_key）。
        EmailSendJob job = new EmailSendJob();
        job.setOwnerId(ownerId);
        job.setAccountId(request.accountId());
        job.setCompanyId(request.companyId());
        job.setContactId(parseContactId(request.contactId()));
        job.setToEmail(request.to());
        job.setSubject(request.subject());
        job.setBody(request.body());
        job.setTemplateId(request.templateId());
        job.setAiGenerated(request.aiGenerated() != null && request.aiGenerated());
        job.setApprovalId(approval.getId());
        job.setFingerprint(fingerprint);
        job.setIdempotencyKey(request.idempotencyKey());
        job.setStatus("QUEUED");
        job.setChecks(Json.write(precheck));
        job.setScheduleAt(request.scheduleAt());
        job.setReplyToEmailId(request.replyToEmailId());
        job.setFollowupTaskId(request.followupTaskId());
        sendJobMapper.insert(job);
        accountMapper.incrementQueued(ownerId, account.getId());

        // 7) Outbox 事件（业务记录与事件同事务提交）。
        String traceId = java.util.UUID.randomUUID().toString();
        outboxWriter.append(ownerId, EventContract.AGGREGATE_EMAIL_SEND_JOB,
                job.getId(), EventContract.EVENT_EMAIL_SEND_QUEUED, EventContract.TOPIC_EMAIL_SEND,
                1, traceId, Map.of("jobId", job.getId(), "fingerprint", fingerprint));

        log.info("邮件发送已受理 owner={} jobId={} accountId={} fingerprint={} checks={}",
                ownerId, job.getId(), request.accountId(), fingerprint, precheck.blocking().size());
        return new EmailSendResult(toView(job, null), false);
    }

    /** 作业分页（keyword 可选：收件人/主题搜索）+ 统计卡。 */
    public SendJobsPage page(long ownerId, String keyword, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        List<EmailSendJob> rows = keyword == null || keyword.isBlank()
                ? sendJobMapper.findPage(ownerId, size, offset)
                : sendJobMapper.findPageFiltered(ownerId, keyword, size, offset);
        long total = keyword == null || keyword.isBlank()
                ? sendJobMapper.count(ownerId)
                : sendJobMapper.countFiltered(ownerId, keyword);
        List<SendJobView> records = rows.stream().map(job -> toView(job, null)).toList();
        return new SendJobsPage(records, total, page, size, stats(ownerId));
    }

    /** 作业详情。 */
    public SendJobView get(long ownerId, long id) {
        EmailSendJob job = sendJobMapper.findById(ownerId, id);
        if (job == null) {
            return null;
        }
        return toView(job, null);
    }

    /** 作业统计卡（一条分组查询）。 */
    public SendJobStats stats(long ownerId) {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (EmailSendJobMapper.StatusCount row : sendJobMapper.countByStatusForOwner(ownerId)) {
            byStatus.put(row.status(), row.count());
        }
        return new SendJobStats(
                total(byStatus), value(byStatus, "QUEUED"), value(byStatus, "ACCEPTED"),
                value(byStatus, "FAILED"), value(byStatus, "UNKNOWN"), value(byStatus, "BLOCKED"),
                value(byStatus, "PAUSED"), value(byStatus, "CANCELLED"),
                value(byStatus, "replied"), value(byStatus, "bounced"));
    }

    // ---------------------------------------------------------------------
    // 内部
    // ---------------------------------------------------------------------

    private EmailAccount requireAccount(long ownerId, Long accountId) {
        if (accountId == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "未选择发件邮箱账号",
                    com.pcb.leadintelligence.platform.web.ErrorDetails.of(
                            "VALIDATION_FAILED",
                            java.util.List.of(new com.pcb.leadintelligence.platform.error.FieldErrorItem(
                                    "accountId", "VALIDATION_FAILED", "必须选择发件邮箱账号"))));
        }
        EmailAccount account = accountMapper.findById(ownerId, accountId);
        if (account == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "邮箱账号不存在: " + accountId);
        }
        return account;
    }

    private long total(Map<String, Long> byStatus) {
        return byStatus.values().stream().mapToLong(Long::longValue).sum();
    }

    private long value(Map<String, Long> byStatus, String key) {
        return byStatus.getOrDefault(key, 0L);
    }

    /** DTO 字符串 contactId → Long（非法/空按 null）。 */
    private Long parseContactId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 作业 → 视图（checks 为预检快照，events 为审计事件；批准人信息在审批快照）。 */
    private SendJobView toView(EmailSendJob job, List<SendJobEvent> events) {
        List<SendJobEvent> audit = events == null ? List.of(new SendJobEvent(
                job.getCreatedAt(), "queued", "已受理（人工批准）")) : events;
        return new SendJobView(
                job.getId(), null, job.getAccountId(), job.getCompanyId(), String.valueOf(job.getContactId()),
                job.getToEmail(), job.getSubject(), job.getBody(), job.getTemplateId(),
                job.getTemplateVersion(), job.getAiGenerated(),
                null, null, null,
                job.getScheduleAt(), job.getCreatedAt(), job.getStatus(), job.getMessageId(),
                job.getReplyToEmailId(), null, job.getFollowupTaskId(),
                Json.read(job.getChecks(), PrecheckResult.class), job.getIdempotencyKey(),
                audit, List.of(), job.getError(), Map.of(),
                null, null, null, null, false, null, false, null);
    }

    /** JSON 小工具（checks/snapshot JSONB 列以字符串承载）。 */
    private static final class Json {
        static String write(Object value) {
            try {
                return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
            } catch (Exception ex) {
                return String.valueOf(value);
            }
        }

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
