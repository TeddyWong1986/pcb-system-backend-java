package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_campaigns}（迁移 V12）：批次 Campaign。
 *
 * <p>状态机：{@code DRAFT → SCHEDULED/RUNNING → PAUSED → COMPLETED|CANCELLED}。
 * 逐收件人审批在受理时执行：每个收件人独立预检 + 审批快照，通过的入队发送作业，
 * 拦截的标 BLOCKED 并保留原因（Campaign 不得因一条拦截而整批失败，EMAIL-FLOW §4）。
 */
@TableName("email_campaigns")
public class EmailCampaign {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String name;

    private Long templateId;

    private Long accountId;

    /** DRAFT / SCHEDULED / RUNNING / PAUSED / COMPLETED / CANCELLED。 */
    private String status;

    private OffsetDateTime scheduleAt;

    private OffsetDateTime approvedAt;

    private Long approvedBy;

    private Integer targetCount;

    private Integer sentCount;

    private Integer blockedCount;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public OffsetDateTime getScheduleAt() {
        return scheduleAt;
    }

    public void setScheduleAt(OffsetDateTime scheduleAt) {
        this.scheduleAt = scheduleAt;
    }

    public OffsetDateTime getApprovedAt() {
        return approvedAt;
    }

    public void setApprovedAt(OffsetDateTime approvedAt) {
        this.approvedAt = approvedAt;
    }

    public Long getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(Long approvedBy) {
        this.approvedBy = approvedBy;
    }

    public Integer getTargetCount() {
        return targetCount;
    }

    public void setTargetCount(Integer targetCount) {
        this.targetCount = targetCount;
    }

    public Integer getSentCount() {
        return sentCount;
    }

    public void setSentCount(Integer sentCount) {
        this.sentCount = sentCount;
    }

    public Integer getBlockedCount() {
        return blockedCount;
    }

    public void setBlockedCount(Integer blockedCount) {
        this.blockedCount = blockedCount;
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
