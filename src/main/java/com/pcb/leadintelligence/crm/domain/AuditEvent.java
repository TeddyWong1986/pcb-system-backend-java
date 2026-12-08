package com.pcb.leadintelligence.crm.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 审计事件（audit_events，J01 建表）。J06 时间线的 CRM 来源事件从这里取。
 */
@TableName(value = "audit_events", autoResultMap = true)
public class AuditEvent {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ownerId;
    private String entityType;
    private Long entityId;
    private String action;
    private Long actorId;
    private String requestId;

    @TableField(value = "before_data", typeHandler = com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class)
    private Object beforeData;

    @TableField(value = "after_data", typeHandler = com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class)
    private Object afterData;

    private Instant occurredAt;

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

    public String getEntityType() {
        return entityType;
    }

    public void setEntityType(String entityType) {
        this.entityType = entityType;
    }

    public Long getEntityId() {
        return entityId;
    }

    public void setEntityId(Long entityId) {
        this.entityId = entityId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public Long getActorId() {
        return actorId;
    }

    public void setActorId(Long actorId) {
        this.actorId = actorId;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public Object getBeforeData() {
        return beforeData;
    }

    public void setBeforeData(Object beforeData) {
        this.beforeData = beforeData;
    }

    public Object getAfterData() {
        return afterData;
    }

    public void setAfterData(Object afterData) {
        this.afterData = afterData;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }
}
