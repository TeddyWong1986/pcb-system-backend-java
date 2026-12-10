package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_send_jobs}（迁移 V11 + V12）：审批后事务内写入的发送作业。
 *
 * <p>{@code idempotencyKey} 在 owner 维度唯一：重试同键返回同一作业，不产生重复邮件。
 * {@code status} 初始 {@code QUEUED}；ACCEPTED/FAILED/UNKNOWN 由 J15 发送 Worker 推进。
 *
 * <h2>J15 发送权与三分法</h2>
 * <ul>
 *   <li>{@code leaseOwner}/{@code leaseToken}/{@code leaseExpiresAt}：抢占发送权的栅栏，
 *       多 Worker 并发时只有一个能 claim（{@code status='QUEUED'} 条件更新）；</li>
 *   <li>{@code messageId}：首次受理时生成的<b>稳定 Message-ID</b>，跨重试不变，
 *       审计与人工核对用（EMAIL-FLOW §5.3，TBD-10 冻结为「生成后保持不变」）；</li>
 *   <li>{@code smtpMessageId}：SMTP 服务器接受事实（明确接受时记录）；</li>
 *   <li>{@code workerChecks}：发信前重校验快照（入队前与发信前双重校验）；</li>
 *   <li>{@code reconcile}：人工核对结果（UNKNOWN 停止盲目重发后由人工核对）；</li>
 *   <li>{@code attempt}/{@code maxAttempts}/{@code nextAttemptAt}：暂时失败的安全重试
 *       （认证失败等永久失败不自动重发）。</li>
 * </ul>
 */
@TableName("email_send_jobs")
public class EmailSendJob {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long accountId;

    private Long companyId;

    private Long contactId;

    private String toEmail;

    private String subject;

    private String body;

    private Long templateId;

    private Integer templateVersion;

    private Boolean aiGenerated;

    private Long approvalId;

    private String fingerprint;

    private String idempotencyKey;

    private String status;

    /** JSONB 预检结果快照，Java 侧以字符串承载。 */
    private String checks;

    private OffsetDateTime scheduleAt;

    private Long replyToEmailId;

    private Long followupTaskId;

    /** 稳定 Message-ID（首次受理生成，跨重试不变）。 */
    private String messageId;

    /** SMTP 服务器接受事实（明确接受时记录）。 */
    private String smtpMessageId;

    private String error;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private Long version;

    // ---------------------------------------------------------------------
    // J15（V12 迁移）：发送权栅栏、稳定 Message-ID、双重校验与三分法
    // ---------------------------------------------------------------------

    /** 所属 Campaign（单发为 null）。 */
    private Long campaignId;

    /** 租约持有者（Worker 标识），claim 时写入。 */
    private String leaseOwner;

    /** 租约令牌（ fencing token ），claim 时写入。 */
    private String leaseToken;

    private OffsetDateTime leaseExpiresAt;

    /** 已尝试次数（claim 时 +1）。 */
    private Integer attempt;

    private Integer maxAttempts;

    /** 暂时失败退避后的下次可抢时间（null=立即可抢）。 */
    private OffsetDateTime nextAttemptAt;

    /** JSONB 发信前重校验快照，Java 侧以字符串承载。 */
    private String workerChecks;

    /** JSONB 人工核对结果，Java 侧以字符串承载。 */
    private String reconcile;

    private OffsetDateTime sentAt;

    /** 业务拦截原因（抑制/回复/失效审批等，保留可审计原因）。 */
    private String blockedReason;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public Long getContactId() {
        return contactId;
    }

    public void setContactId(Long contactId) {
        this.contactId = contactId;
    }

    public String getToEmail() {
        return toEmail;
    }

    public void setToEmail(String toEmail) {
        this.toEmail = toEmail;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public String getBody() {
        return body;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Integer getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(Integer templateVersion) {
        this.templateVersion = templateVersion;
    }

    public Boolean getAiGenerated() {
        return aiGenerated;
    }

    public void setAiGenerated(Boolean aiGenerated) {
        this.aiGenerated = aiGenerated;
    }

    public Long getApprovalId() {
        return approvalId;
    }

    public void setApprovalId(Long approvalId) {
        this.approvalId = approvalId;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public void setFingerprint(String fingerprint) {
        this.fingerprint = fingerprint;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getChecks() {
        return checks;
    }

    public void setChecks(String checks) {
        this.checks = checks;
    }

    public OffsetDateTime getScheduleAt() {
        return scheduleAt;
    }

    public void setScheduleAt(OffsetDateTime scheduleAt) {
        this.scheduleAt = scheduleAt;
    }

    public Long getReplyToEmailId() {
        return replyToEmailId;
    }

    public void setReplyToEmailId(Long replyToEmailId) {
        this.replyToEmailId = replyToEmailId;
    }

    public Long getFollowupTaskId() {
        return followupTaskId;
    }

    public void setFollowupTaskId(Long followupTaskId) {
        this.followupTaskId = followupTaskId;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    // ---------------------------------------------------------------------
    // J15 字段访问器
    // ---------------------------------------------------------------------

    public Long getCampaignId() {
        return campaignId;
    }

    public void setCampaignId(Long campaignId) {
        this.campaignId = campaignId;
    }

    public String getLeaseOwner() {
        return leaseOwner;
    }

    public void setLeaseOwner(String leaseOwner) {
        this.leaseOwner = leaseOwner;
    }

    public String getLeaseToken() {
        return leaseToken;
    }

    public void setLeaseToken(String leaseToken) {
        this.leaseToken = leaseToken;
    }

    public OffsetDateTime getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public void setLeaseExpiresAt(OffsetDateTime leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public Integer getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(Integer maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public void setNextAttemptAt(OffsetDateTime nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public String getSmtpMessageId() {
        return smtpMessageId;
    }

    public void setSmtpMessageId(String smtpMessageId) {
        this.smtpMessageId = smtpMessageId;
    }

    public String getWorkerChecks() {
        return workerChecks;
    }

    public void setWorkerChecks(String workerChecks) {
        this.workerChecks = workerChecks;
    }

    public String getReconcile() {
        return reconcile;
    }

    public void setReconcile(String reconcile) {
        this.reconcile = reconcile;
    }

    public OffsetDateTime getSentAt() {
        return sentAt;
    }

    public void setSentAt(OffsetDateTime sentAt) {
        this.sentAt = sentAt;
    }

    public String getBlockedReason() {
        return blockedReason;
    }

    public void setBlockedReason(String blockedReason) {
        this.blockedReason = blockedReason;
    }
}
