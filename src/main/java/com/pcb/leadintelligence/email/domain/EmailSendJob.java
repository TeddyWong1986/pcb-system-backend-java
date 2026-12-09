package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_send_jobs}（迁移 V11）：审批后事务内写入的发送作业。
 *
 * <p>{@code idempotencyKey} 在 owner 维度唯一：重试同键返回同一作业，不产生重复邮件。
 * {@code status} 初始 {@code QUEUED}；ACCEPTED/FAILED 的推进由 J16 发送 Worker 完成。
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

    private String messageId;

    private String error;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private Long version;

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
}
