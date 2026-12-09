package com.pcb.leadintelligence.platform.messaging.outbox;

import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.EventCodec;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

/**
 * Outbox 写入端（J09，API-04.03）。
 *
 * <p><b>必须在业务事务内调用</b>：业务记录与 Outbox 行一起提交，Kafka 不可用时请求仍然成功，
 * 恢复后由 {@link OutboxPublisher} 重投（{@code BACKEND-DEPLOYMENT.md}「数据与故障恢复」）。
 * 反过来，任何「先写库再直接发 Kafka」的写法都会在发送失败时留下一个永远没有事件的任务。
 *
 * <p>这里<b>不</b>发送任何东西，也不开事务：调用方已有事务时加入，没有事务时每条语句自动提交——
 * 后者在生产路径上是错误的用法，因此 {@link #append} 只由 {@code CrawlTaskService} 在事务内调用。
 */
@Component
public class OutboxWriter {

    private final OutboxEventMapper mapper;
    private final EventCodec codec;

    public OutboxWriter(OutboxEventMapper mapper, EventCodec codec) {
        this.mapper = mapper;
        this.codec = codec;
    }

    /**
     * 追加一条待发布事件。
     *
     * @param ownerId       归属 Owner（多租户隔离的第一维，事件消费方据此拒绝越权）
     * @param aggregateType 聚合类型（{@link EventContract#AGGREGATE_CRAWL_TASK} 等）
     * @param aggregateId   聚合 ID
     * @param eventType     事件类型（{@link EventContract#isKnownEventType} 能识别的值）
     * @param topic         目标 topic
     * @param attempt       业务尝试号：同一业务动作的第几次执行，消费端用它拒绝过期结果
     * @param traceId       上游 {@code X-Request-Id}，可为空
     * @param payload       业务载荷（不含封套字段）
     * @return 事件 ID（写入即可用于日志关联）
     */
    public UUID append(long ownerId, String aggregateType, long aggregateId, String eventType,
                       String topic, int attempt, String traceId, Map<String, Object> payload) {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(), eventType, EventContract.SCHEMA_VERSION, ownerId,
                aggregateType, aggregateId, attempt, Instant.now(), traceId, payload);
        OutboxEvent row = new OutboxEvent();
        row.setEventId(envelope.eventId().toString());
        row.setOwnerId(ownerId);
        row.setAggregateType(aggregateType);
        row.setAggregateId(aggregateId);
        row.setEventType(eventType);
        row.setTopic(topic);
        row.setPartitionKey(EventContract.partitionKey(aggregateType, aggregateId));
        row.setSchemaVersion(EventContract.SCHEMA_VERSION);
        row.setAttempt(attempt);
        row.setTraceId(traceId);
        row.setOccurredAt(OffsetDateTime.ofInstant(envelope.occurredAt(), ZoneOffset.UTC));
        // 只存 payload 部分：封套字段已经是列，重复存一份会让「列与 JSON 不一致」成为可能。
        // 发布器 rebuildEnvelope 用 decodePayload 读回这一列，两处必须严格对应（encode 存整封套会读错）。
        row.setPayload(codec.encodePayload(envelope.payload()));
        row.setStatus("PENDING");
        row.setAvailableAt(OffsetDateTime.now(ZoneOffset.UTC));
        row.setPublishAttempts(0);
        row.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        // 显式 insertEvent 而不是 BaseMapper.insert：uuid / jsonb 列必须 CAST（详见 OutboxEventMapper）。
        mapper.insertEvent(row.getEventId(), row.getOwnerId(), row.getAggregateType(), row.getAggregateId(),
                row.getEventType(), row.getTopic(), row.getPartitionKey(), row.getSchemaVersion(),
                row.getAttempt(), row.getTraceId(), row.getOccurredAt(), row.getPayload(), row.getStatus(),
                row.getAvailableAt(), row.getPublishAttempts(), row.getCreatedAt());
        return envelope.eventId();
    }
}
