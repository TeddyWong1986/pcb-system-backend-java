package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_campaign_targets}（迁移 V12）：Campaign 逐收件人审批与发送状态。
 *
 * <p>状态：{@code PENDING → QUEUED → SENT / BLOCKED / CANCELLED / SKIPPED}。
 * 逐人拦截只影响该收件人（标 BLOCKED + 原因），不牵连整批（EMAIL-FLOW §4）。
 */
@TableName("email_campaign_targets")
public class EmailCampaignTarget {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long campaignId;

    private Long companyId;

    private Long contactId;

    private String email;

    /** PENDING / QUEUED / SENT / BLOCKED / CANCELLED / SKIPPED。 */
    private String status;

    /** 库里列名是 {@code reason}（V12），对外的字段语义是「拦截原因」。 */
    @TableField("reason")
    private String blockedReason;

    private Long sendJobId;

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

    public Long getCampaignId() {
        return campaignId;
    }

    public void setCampaignId(Long campaignId) {
        this.campaignId = campaignId;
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

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getBlockedReason() {
        return blockedReason;
    }

    public void setBlockedReason(String blockedReason) {
        this.blockedReason = blockedReason;
    }

    public Long getSendJobId() {
        return sendJobId;
    }

    public void setSendJobId(Long sendJobId) {
        this.sendJobId = sendJobId;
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
