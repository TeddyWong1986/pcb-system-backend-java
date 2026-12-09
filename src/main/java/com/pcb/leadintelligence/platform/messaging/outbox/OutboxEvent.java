package com.pcb.leadintelligence.platform.messaging.outbox;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import com.pcb.leadintelligence.platform.persistence.UuidTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code outbox_events} 持久化实体（迁移 V6）。
 *
 * <p>封套字段落成独立列而不是只塞进 payload：发布器从列重建封套，数据库里看到的就是实际发出去的那一份。
 * 租约字段（leaseOwner / leaseToken / leaseExpiresAt）让「抢占 → 发送 → 按租约确认」成为可判定的事：
 * 只有仍持有同一 token 的行才能被标记 PUBLISHED，进程崩溃后过期租约由其他 Worker 重投。
 */
@TableName(value = "outbox_events", autoResultMap = true)
public class OutboxEvent {

    @TableId(type = IdType.INPUT)
    @TableField(typeHandler = UuidTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String eventId;

    private Long ownerId;

    private String aggregateType;

    private Long aggregateId;

    private String eventType;

    private String topic;

    private String partitionKey;

    private Integer schemaVersion;

    /** 业务尝试号，来自事件封套；投递重试次数另记在 {@link #publishAttempts}。 */
    private Integer attempt;

    private String traceId;

    private OffsetDateTime occurredAt;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String payload;

    private String status;

    private OffsetDateTime availableAt;

    private Integer publishAttempts;

    private String leaseOwner;

    @TableField(typeHandler = UuidTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String leaseToken;

    private OffsetDateTime leaseExpiresAt;

    private OffsetDateTime publishedAt;

    private String lastError;

    private OffsetDateTime createdAt;

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public void setAggregateType(String aggregateType) {
        this.aggregateType = aggregateType;
    }

    public Long getAggregateId() {
        return aggregateId;
    }

    public void setAggregateId(Long aggregateId) {
        this.aggregateId = aggregateId;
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

    public String getPartitionKey() {
        return partitionKey;
    }

    public void setPartitionKey(String partitionKey) {
        this.partitionKey = partitionKey;
    }

    public Integer getSchemaVersion() {
        return schemaVersion;
    }

    public void setSchemaVersion(Integer schemaVersion) {
        this.schemaVersion = schemaVersion;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public OffsetDateTime getAvailableAt() {
        return availableAt;
    }

    public void setAvailableAt(OffsetDateTime availableAt) {
        this.availableAt = availableAt;
    }

    public Integer getPublishAttempts() {
        return publishAttempts;
    }

    public void setPublishAttempts(Integer publishAttempts) {
        this.publishAttempts = publishAttempts;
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

    public OffsetDateTime getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(OffsetDateTime publishedAt) {
        this.publishedAt = publishedAt;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
