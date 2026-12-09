package com.pcb.leadintelligence.platform.messaging.inbox;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.UuidTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code consumer_inbox} 持久化实体（迁移 V6）。
 *
 * <p>一行代表「某个消费组见过某个事件」。唯一键 {@code (consumer_group, event_id)} 就是去重本身：
 * 重复投递在插入时撞约束，业务副作用不会发生第二次。{@code business_key} 是第二道闸门，
 * 拦住「同一业务结果换了消息 ID」（例如发布器崩溃后重投、或上游重建了事件）。
 */
@TableName(value = "consumer_inbox", autoResultMap = true)
public class InboxRecord {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String consumerGroup;

    @TableField(typeHandler = UuidTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String eventId;

    private String topic;

    private Integer partitionNo;

    private Long offsetNo;

    private String businessKey;

    private String payloadHash;

    /** PROCESSING / DONE / FAILED / DEAD_LETTER（数据库 CHECK 约束兜底）。 */
    private String status;

    private Integer attempt;

    private OffsetDateTime receivedAt;

    private OffsetDateTime processedAt;

    private String lastError;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public Integer getPartitionNo() {
        return partitionNo;
    }

    public void setPartitionNo(Integer partitionNo) {
        this.partitionNo = partitionNo;
    }

    public Long getOffsetNo() {
        return offsetNo;
    }

    public void setOffsetNo(Long offsetNo) {
        this.offsetNo = offsetNo;
    }

    public String getBusinessKey() {
        return businessKey;
    }

    public void setBusinessKey(String businessKey) {
        this.businessKey = businessKey;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public void setPayloadHash(String payloadHash) {
        this.payloadHash = payloadHash;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public OffsetDateTime getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }

    public OffsetDateTime getProcessedAt() {
        return processedAt;
    }

    public void setProcessedAt(OffsetDateTime processedAt) {
        this.processedAt = processedAt;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }
}
