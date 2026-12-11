package com.pcb.leadintelligence.email.worker;

import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.domain.EmailApproval;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPrecheckRequest;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailApprovalMapper;
import com.pcb.leadintelligence.email.mapper.EmailCampaignMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.email.service.EmailPrecheckService;
import com.pcb.leadintelligence.email.smtp.EmailSmtpSendCommand;
import com.pcb.leadintelligence.email.smtp.EmailSmtpTransport;
import com.pcb.leadintelligence.email.smtp.SmtpSendResult;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxWriter;
import com.pcb.leadintelligence.settings.service.CredentialVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 发信 Worker（J15，EMAIL-FLOW §5）：消费 QUEUED 作业，真实发送并推进三分法状态。
 *
 * <h2>双重校验</h2>
 * <ul>
 *   <li><b>入队前</b>：受理时的预检 + 人工批准（EmailSendService，受理即拦截）；</li>
 *   <li><b>发信前</b>：本 Worker claim 之前重跑预检（抑制名单、账号授权、回复、限额）
 *       + 审批快照有效性，拦截的标 BLOCKED 保留可审计原因。</li>
 * </ul>
 *
 * <h2>抢占栅栏</h2>
 * {@link EmailSendJobMapper#claimOne} 以 {@code status='QUEUED'} 条件更新抢占发送权，
 * 多 Worker 并发时只有一个成功（fencing token），其余读到 0 行跳过。
 *
 * <h2>三分法</h2>
 * ACCEPTED 记接受事实（smtp_message_id）；FAILED 记原因，暂时失败安全重试
 * （退避 + 上限），认证失败等永久失败不自动重发；UNKNOWN 停止盲目重发，
 * 保留 Message-ID 待人工核对（{@link #reconcile}）。
 */
@Component
public class EmailSendWorker {

    private static final Logger log = LoggerFactory.getLogger(EmailSendWorker.class);

    /** 暂时失败退避基数（30s 起，指数退避，封顶 15 分钟）。 */
    private static final long BACKOFF_BASE_SECONDS = 30;
    private static final long BACKOFF_CAP_SECONDS = 900;

    private final EmailSendJobMapper sendJobMapper;
    private final EmailAccountMapper accountMapper;
    private final EmailApprovalMapper approvalMapper;
    private final EmailCampaignMapper campaignMapper;
    private final EmailPrecheckService precheckService;
    private final CredentialVaultService vaultService;
    private final EmailSmtpTransport transport;
    private final OutboxWriter outboxWriter;
    private final com.pcb.leadintelligence.followup.service.FollowupService followupService;

    @Value("${app.email.worker.batch-size:20}")
    private int batchSize;

    public EmailSendWorker(EmailSendJobMapper sendJobMapper,
                            EmailAccountMapper accountMapper,
                            EmailApprovalMapper approvalMapper,
                            EmailCampaignMapper campaignMapper,
                            EmailPrecheckService precheckService,
                            CredentialVaultService vaultService,
                            EmailSmtpTransport transport,
                            OutboxWriter outboxWriter,
                            com.pcb.leadintelligence.followup.service.FollowupService followupService) {
        this.sendJobMapper = sendJobMapper;
        this.accountMapper = accountMapper;
        this.approvalMapper = approvalMapper;
        this.campaignMapper = campaignMapper;
        this.precheckService = precheckService;
        this.vaultService = vaultService;
        this.transport = transport;
        this.outboxWriter = outboxWriter;
        this.followupService = followupService;
    }

    /** 轮询入口（worker 角色调度；API 角色无 @EnableScheduling 不触发）。 */
    @Scheduled(fixedDelayString = "${app.email.worker.interval-ms:5000}")
    public void tick() {
        List<EmailSendJob> candidates = sendJobMapper.findClaimCandidatesAll(batchSize);
        for (EmailSendJob job : candidates) {
            try {
                process(job);
            } catch (RuntimeException ex) {
                // 单作业异常不得中断整批轮询（其余作业继续）。
                log.error("发信作业处理异常 jobId={} owner={}", job.getId(), job.getOwnerId(), ex);
            }
        }
    }

    /**
     * 处理单个作业：发信前重校验 → 抢占 → 发送 → 三分法回写。
     *
     * <p>可重复调用（幂等）：claim 栅栏保证只有一个 Worker 进入发送段。
     */
    public void process(EmailSendJob job) {
        long ownerId = job.getOwnerId();
        long jobId = job.getId();

        // 1) 发信前重校验：审批快照 + 预检（抑制/授权/回复/限额/收件地址）。
        String blockedReason = revalidateBeforeSend(job);
        if (blockedReason != null) {
            sendJobMapper.markBlocked(ownerId, jobId, blockedReason);
            audit(ownerId, jobId, EventContract.EVENT_EMAIL_SEND_BLOCKED, blockedReason);
            campaignFinalize(ownerId, job, "BLOCKED");
            log.info("发信前重校验拦截 jobId={} owner={} reason={}", jobId, ownerId, blockedReason);
            return;
        }

        // 2) 抢占发送权（status='QUEUED' 条件栅栏；0 行 = 已被抢占/暂停/取消）。
        //    worker_checks 记录发信前重校验留痕（入队前 checks + 发信前 recheck 时间）。
        String workerChecks = "{\"recheckedAt\":\"" + OffsetDateTime.now()
                + "\",\"enqueueChecks\":" + job.getChecks() + "}";
        String leaseToken = UUID.randomUUID().toString();
        if (sendJobMapper.claimOne(ownerId, jobId, workerId(), leaseToken, workerChecks) == 0) {
            log.debug("作业已被其他 Worker 抢占或状态变化，跳过 jobId={}", jobId);
            return;
        }

        // 3) 真实发送（稳定 Message-ID 透传，重试复用同一 ID）。
        EmailAccount account = accountMapper.findById(ownerId, job.getAccountId());
        String password = account == null ? null
                : vaultService.reveal(ownerId, "smtp", "account:" + job.getAccountId());
        SmtpSendResult result = transport.send(new EmailSmtpSendCommand(
                ownerId, account == null ? null : account.getEmailAddress(), password,
                job.getToEmail(), job.getSubject(), job.getBody(),
                job.getMessageId(), null,
                // 连接参数取账号自身配置：多账号可能连不同服务商（全局配置只是兜底）。
                account == null ? null : account.getSmtpHost(),
                account == null ? null : account.getSmtpPort(),
                account == null ? null : account.getSmtpSecurity()));

        // 4) 三分法回写。
        switch (result.outcome()) {
            case ACCEPTED -> {
                sendJobMapper.markAccepted(ownerId, jobId, result.serverMessageId());
                if (account != null) {
                    // sent_today +1、queued -1（账号维度限额计数与 J13 一致）。
                    accountMapper.markAccepted(ownerId, account.getId());
                }
                audit(ownerId, jobId, EventContract.EVENT_EMAIL_SEND_ACCEPTED,
                        "accepted smtpMessageId=" + result.serverMessageId());
                campaignFinalize(ownerId, job, "ACCEPTED");
                log.info("邮件已发送（明确接受）jobId={} smtpMessageId={}", jobId, result.serverMessageId());
                // J16：关联跟进任务自动完成（EMAIL_SENT）并幂等生成下一步。
                // 用独立事务边界之外的调用；失败不得回滚已接受事实，故捕获后记日志。
                try {
                    followupService.onSendAccepted(ownerId, jobId, job.getFollowupTaskId(),
                            "System (auto)");
                    // 无关联任务的首次出站：按 autoCreateTasks 开关生成跟进计划。
                    if (job.getFollowupTaskId() == null && job.getCompanyId() != null) {
                        followupService.ensurePlanStarted(ownerId, job.getCompanyId(), job.getContactId());
                    }
                } catch (RuntimeException ex) {
                    log.error("跟进任务联动失败（发信已接受，不回滚）jobId={} taskId={}",
                            jobId, job.getFollowupTaskId(), ex);
                }
            }
            case FAILED -> handleFailure(job, result.error());
            case UNKNOWN -> {
                sendJobMapper.markUnknown(ownerId, jobId, result.error());
                audit(ownerId, jobId, EventContract.EVENT_EMAIL_SEND_UNKNOWN,
                        "结果未知，停止盲目重发，待人工核对 messageId=" + job.getMessageId());
                // target 同步落 UNKNOWN：批次详情必须显示「结果未知」，不能停在 QUEUED
                // 让运维误以为还会自动再发一次。
                campaignFinalize(ownerId, job, "UNKNOWN");
                log.warn("SMTP 结果未知 jobId={} error={}（保持 UNKNOWN，停止盲目重发）", jobId, result.error());
            }
        }
    }

    /** 暂时失败：未达上限且非永久失败 → QUEUED + 退避；否则终态 FAILED。 */
    private void handleFailure(EmailSendJob job, String error) {
        long ownerId = job.getOwnerId();
        long jobId = job.getId();
        int attempt = job.getAttempt() == null ? 1 : job.getAttempt();
        int maxAttempts = job.getMaxAttempts() == null ? 5 : job.getMaxAttempts();
        boolean permanent = isPermanentFailure(error);
        if (!permanent && attempt < maxAttempts) {
            OffsetDateTime next = OffsetDateTime.now().plus(backoff(attempt));
            sendJobMapper.markFailed(ownerId, jobId, "QUEUED", error, next);
            log.warn("暂时失败，退避重试 jobId={} attempt={} nextAt={} error={}", jobId, attempt, next, error);
        } else {
            sendJobMapper.markFailed(ownerId, jobId, "FAILED", error, null);
            campaignFinalize(ownerId, job, "FAILED");
            log.warn("发送失败终态 jobId={} permanent={} error={}", jobId, permanent, error);
        }
    }

    /** 永久失败判定：认证失败/凭据缺失等不自动重发（EMAIL-FLOW §5.3）。 */
    private static boolean isPermanentFailure(String error) {
        if (error == null) {
            return false;
        }
        String lowered = error.toLowerCase();
        return lowered.contains("认证失败") || lowered.contains("auth")
                || lowered.contains("credential") || lowered.contains("凭据");
    }

    /** 指数退避：30s * 2^(attempt-1)，封顶 15 分钟。 */
    private static Duration backoff(int attempt) {
        long seconds = Math.min(BACKOFF_CAP_SECONDS,
                BACKOFF_BASE_SECONDS * (1L << Math.max(0, attempt - 1)));
        return Duration.ofSeconds(seconds);
    }

    /**
     * 发信前重校验：审批快照有效性 + 预检 blocking 项。
     *
     * @return 拦截原因；null = 通过
     */
    private String revalidateBeforeSend(EmailSendJob job) {
        long ownerId = job.getOwnerId();
        EmailApproval approval = approvalMapper.findById(ownerId, job.getApprovalId());
        if (approval == null) {
            return "approval_missing";
        }
        if (approval.getExpiresAt() != null && approval.getExpiresAt().isBefore(OffsetDateTime.now())) {
            return "approval_expired";
        }
        var precheck = precheckService.precheck(ownerId, new EmailPrecheckRequest(
                job.getAccountId(), job.getTemplateId(), job.getSubject(), job.getBody(),
                job.getCompanyId(), job.getContactId() == null ? null : String.valueOf(job.getContactId()),
                job.getToEmail()));
        if (!precheck.blocking().isEmpty()) {
            var first = precheck.blocking().get(0);
            return first.key() + ": " + first.message();
        }
        return null;
    }

    /**
     * Campaign 维度回写（单发作业 campaignId 为 null 时跳过）。
     *
     * <p>target 状态与作业三分法同名（ACCEPTED/FAILED/UNKNOWN/BLOCKED），前端逐人状态列
     * 才能如实呈现；批次级 sentCount 由 Campaign 服务按 target 计数汇总，不另存副本。
     * 最后一个收件人落终态时把 Campaign 置 COMPLETED（原型 ticker 的收尾行为）。
     */
    private void campaignFinalize(long ownerId, EmailSendJob job, String status) {
        if (job.getCampaignId() == null) {
            return;
        }
        campaignMapper.finalizeTargetBySendJob(ownerId, job.getId(), status);
        if ("ACCEPTED".equals(status)) {
            campaignMapper.incrementSent(ownerId, job.getCampaignId());
        } else if ("BLOCKED".equals(status)) {
            campaignMapper.incrementBlocked(ownerId, job.getCampaignId());
        }
        if (campaignMapper.countOpenTargets(ownerId, job.getCampaignId()) == 0) {
            campaignMapper.updateStatus(ownerId, job.getCampaignId(), "COMPLETED");
        }
    }

    private void audit(long ownerId, long jobId, String eventType, String detail) {
        outboxWriter.append(ownerId, EventContract.AGGREGATE_EMAIL_SEND_JOB, jobId, eventType,
                EventContract.TOPIC_EMAIL_SEND, 1, UUID.randomUUID().toString(),
                Map.of("jobId", jobId, "detail", detail));
    }

    private static String workerId() {
        return "email-send-worker";
    }
}
