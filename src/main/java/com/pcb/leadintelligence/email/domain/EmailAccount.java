package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_accounts} 持久化实体（迁移 V11）。
 *
 * <p>本表**不存任何密码**：SMTP/IMAP 口令只进 {@code credential_vault}
 * （scope {@code smtp}/{@code imap}，reference_key {@code account:{id}}）。逐协议状态
 * （{@code smtpStatus} / {@code imapStatus}）分开记录，保证单边失败可诊断。
 */
@TableName("email_accounts")
public class EmailAccount {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String accountName;

    private String emailAddress;

    private String senderName;

    private String authType;

    private String smtpHost;

    private Integer smtpPort;

    private String smtpSecurity;

    private String smtpUsername;

    private String imapHost;

    private Integer imapPort;

    private String imapSecurity;

    private String imapUsername;

    private Integer dailyLimit;

    private Boolean enabled;

    private Integer sentToday;

    private Integer queued;

    private String smtpStatus;

    private String imapStatus;

    private String smtpMessage;

    private String imapMessage;

    private OffsetDateTime lastTestAt;

    private OffsetDateTime lastSyncAt;

    /** JSONB 同步位点（folder / uidValidity / lastUid），Java 侧以字符串承载。 */
    private String checkpoint;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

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

    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = accountName;
    }

    public String getEmailAddress() {
        return emailAddress;
    }

    public void setEmailAddress(String emailAddress) {
        this.emailAddress = emailAddress;
    }

    public String getSenderName() {
        return senderName;
    }

    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    public String getAuthType() {
        return authType;
    }

    public void setAuthType(String authType) {
        this.authType = authType;
    }

    public String getSmtpHost() {
        return smtpHost;
    }

    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    public Integer getSmtpPort() {
        return smtpPort;
    }

    public void setSmtpPort(Integer smtpPort) {
        this.smtpPort = smtpPort;
    }

    public String getSmtpSecurity() {
        return smtpSecurity;
    }

    public void setSmtpSecurity(String smtpSecurity) {
        this.smtpSecurity = smtpSecurity;
    }

    public String getSmtpUsername() {
        return smtpUsername;
    }

    public void setSmtpUsername(String smtpUsername) {
        this.smtpUsername = smtpUsername;
    }

    public String getImapHost() {
        return imapHost;
    }

    public void setImapHost(String imapHost) {
        this.imapHost = imapHost;
    }

    public Integer getImapPort() {
        return imapPort;
    }

    public void setImapPort(Integer imapPort) {
        this.imapPort = imapPort;
    }

    public String getImapSecurity() {
        return imapSecurity;
    }

    public void setImapSecurity(String imapSecurity) {
        this.imapSecurity = imapSecurity;
    }

    public String getImapUsername() {
        return imapUsername;
    }

    public void setImapUsername(String imapUsername) {
        this.imapUsername = imapUsername;
    }

    public Integer getDailyLimit() {
        return dailyLimit;
    }

    public void setDailyLimit(Integer dailyLimit) {
        this.dailyLimit = dailyLimit;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Integer getSentToday() {
        return sentToday;
    }

    public void setSentToday(Integer sentToday) {
        this.sentToday = sentToday;
    }

    public Integer getQueued() {
        return queued;
    }

    public void setQueued(Integer queued) {
        this.queued = queued;
    }

    public String getSmtpStatus() {
        return smtpStatus;
    }

    public void setSmtpStatus(String smtpStatus) {
        this.smtpStatus = smtpStatus;
    }

    public String getImapStatus() {
        return imapStatus;
    }

    public void setImapStatus(String imapStatus) {
        this.imapStatus = imapStatus;
    }

    public String getSmtpMessage() {
        return smtpMessage;
    }

    public void setSmtpMessage(String smtpMessage) {
        this.smtpMessage = smtpMessage;
    }

    public String getImapMessage() {
        return imapMessage;
    }

    public void setImapMessage(String imapMessage) {
        this.imapMessage = imapMessage;
    }

    public OffsetDateTime getLastTestAt() {
        return lastTestAt;
    }

    public void setLastTestAt(OffsetDateTime lastTestAt) {
        this.lastTestAt = lastTestAt;
    }

    public OffsetDateTime getLastSyncAt() {
        return lastSyncAt;
    }

    public void setLastSyncAt(OffsetDateTime lastSyncAt) {
        this.lastSyncAt = lastSyncAt;
    }

    public String getCheckpoint() {
        return checkpoint;
    }

    public void setCheckpoint(String checkpoint) {
        this.checkpoint = checkpoint;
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
}
