package com.pcb.leadintelligence.platform.messaging.deadletter;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code dead_letter_events} 持久化实体（迁移 V6）。
 *
 * <p>死信不是「垃圾桶」而是<b>可定位的终态失败</b>：{@code sourceType + sourceId} 指向原始行
 * （Outbox 事件 / 作业 / Inbox 记录），{@code attempts} 与 {@code reason} 回答「试了几次、为什么放弃」，
 * {@code payload} 保留最后一份载荷，使人工重放不必再去翻日志。
 *
 * <p>为什么把 {@code payload} 也留一份：原始行可能已被清理或改写；重放需要「当时到底发了什么」，
 * 而 Outbox 的 payload 列会随重试被覆盖 {@code last_error}，只有死信这份是终态快照。
 */
@TableName(value = "dead_letter_events", autoResultMap = true)
public class DeadLetterEvent {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    /** OUTBOX / JOB / INBOX（数据库 CHECK 兜底）。 */
    private String sourceType;

    private String sourceId;

    private String eventType;

    private String topic;

    private Integer attempts;

    /** 终态原因：MAX_ATTEMPTS / UNREADABLE_PAYLOAD / CANCELLED 等。 */
    private String reason;

    private String lastError;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String payload;

    private OffsetDateTime occurredAt;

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

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}
