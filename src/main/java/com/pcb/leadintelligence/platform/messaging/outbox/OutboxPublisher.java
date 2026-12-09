package com.pcb.leadintelligence.platform.messaging.outbox;

import com.pcb.leadintelligence.platform.messaging.EventCodec;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.MessagingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Outbox 发布器（J09，API-04.03）。
 *
 * <p>一次 {@link #dispatchOnce} 的步骤，顺序不可交换：
 * <ol>
 *   <li><b>抢占</b>：短事务里 {@code UPDATE … FOR UPDATE SKIP LOCKED} 打租约。多 Worker 并存时不会重复取同一行；</li>
 *   <li><b>发送</b>：事务外逐条发 Kafka，等 broker 确认（{@code acks=all}）。发送慢不能占着数据库事务；</li>
 *   <li><b>按租约确认</b>：成功置 PUBLISHED，失败累加次数并按指数退避改 available_at，超过上限进死信。</li>
 * </ol>
 *
 * <p><b>至少一次，不是恰好一次</b>：确认前崩溃会重投同一 eventId，因此消费端必须用 Inbox 去重（见
 * {@code InboxGuard}）。这是刻意的取舍——去重放在消费端只需一个唯一索引，放在生产端要两阶段提交。
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventMapper mapper;
    private final KafkaTemplate<String, String> kafka;
    private final EventCodec codec;
    private final MessagingProperties properties;
    private final String workerId;

    public OutboxPublisher(OutboxEventMapper mapper, KafkaTemplate<String, String> kafka,
                           EventCodec codec, MessagingProperties properties, WorkerIdentity identity) {
        this.mapper = mapper;
        this.kafka = kafka;
        this.codec = codec;
        this.properties = properties;
        this.workerId = identity.id();
    }

    /**
     * 抢占并发完一批。
     *
     * @return 本次处理的事件数（0 表示当前没有可发行事件）
     */
    public int dispatchOnce() {
        MessagingProperties.Outbox config = properties.getOutbox();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime leaseUntil = now.plus(config.getLeaseDuration());
        String leaseToken = UUID.randomUUID().toString();
        List<OutboxEvent> batch = mapper.claimBatch(workerId, leaseToken, now, leaseUntil, config.getBatchSize());
        if (batch.isEmpty()) {
            return 0;
        }
        int published = 0;
        for (OutboxEvent row : batch) {
            if (publish(row, leaseToken, config)) {
                published++;
            }
        }
        log.info("Outbox 批次完成：抢占 {} 条，发布成功 {} 条（worker={}）", batch.size(), published, workerId);
        return batch.size();
    }

    /**
     * 发布单条。返回是否成功；失败已按退避写回，不抛出——一条坏事件不该阻断整批。
     */
    private boolean publish(OutboxEvent row, String leaseToken, MessagingProperties.Outbox config) {
        EventEnvelope envelope;
        try {
            envelope = rebuildEnvelope(row);
        } catch (RuntimeException unreadable) {
            // 载荷损坏属不可重试缺陷：直接进死信，避免每轮都重新解析同一条坏数据。
            log.error("Outbox 事件载荷不可解析，转死信 eventId={} type={}", row.getEventId(), row.getEventType(),
                    unreadable);
            mapper.markFailed(row.getEventId(), leaseToken, truncate("Unreadable payload: " + unreadable.getMessage()),
                    OffsetDateTime.now(ZoneOffset.UTC), 1);
            return false;
        }
        try {
            kafka.send(row.getTopic(), row.getPartitionKey(), codec.encode(envelope))
                    .get(config.getSendTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            // 中断说明进程正在收尾：不写退避、不标失败，让租约自然过期后由别的 Worker 重投。
            log.warn("Outbox 发送被中断，事件保持租约待过期重投 eventId={}", row.getEventId());
            return false;
        } catch (ExecutionException | TimeoutException | RuntimeException failure) {
            backoff(row, leaseToken, config, failure);
            return false;
        }
        int updated = mapper.markPublished(row.getEventId(), leaseToken, OffsetDateTime.now(ZoneOffset.UTC));
        if (updated == 0) {
            // 租约已被接管：另一 Worker 已经发过并确认，这里重发是 at-least-once 的必然代价，消费端去重兜住。
            log.warn("Outbox 确认时租约已失效（事件可能被重复投递）eventId={}", row.getEventId());
        }
        return true;
    }

    private void backoff(OutboxEvent row, String leaseToken, MessagingProperties.Outbox config, Exception failure) {
        int nextAttempt = (row.getPublishAttempts() == null ? 0 : row.getPublishAttempts()) + 1;
        OffsetDateTime next = OffsetDateTime.now(ZoneOffset.UTC).plus(backoffDelay(nextAttempt, config));
        int updated = mapper.markFailed(row.getEventId(), leaseToken, truncate(failure.toString()), next,
                config.getMaxAttempts());
        if (nextAttempt >= config.getMaxAttempts()) {
            log.error("Outbox 事件投递超过上限，转死信 eventId={} type={} attempts={}", row.getEventId(),
                    row.getEventType(), nextAttempt, failure);
        } else {
            log.warn("Outbox 投递失败，{} 后重试 eventId={} attempt={}", backoffDelay(nextAttempt, config),
                    row.getEventId(), nextAttempt, failure);
        }
        if (updated == 0) {
            log.warn("Outbox 退避写回时租约已失效 eventId={}", row.getEventId());
        }
    }

    /**
     * 指数退避：{@code base * 2^(attempt-1)}，封顶 {@code maxBackoff}。
     *
     * <p>上限必须有：没有上限时第 10 次重试要等几小时，积压看起来「卡住」而实际只是退避太长。
     */
    static Duration backoffDelay(int attempt, MessagingProperties.Outbox config) {
        long baseMillis = config.getBaseBackoff().toMillis();
        int exponent = Math.max(0, Math.min(attempt - 1, 20));
        long delay = baseMillis << exponent;
        long capped = Math.min(delay, config.getMaxBackoff().toMillis());
        return Duration.ofMillis(capped);
    }

    /** 从 Outbox 的列重建封套（payload 列只存业务载荷）。 */
    EventEnvelope rebuildEnvelope(OutboxEvent row) {
        return new EventEnvelope(
                UUID.fromString(row.getEventId()),
                row.getEventType(),
                row.getSchemaVersion() == null ? EventContract.SCHEMA_VERSION : row.getSchemaVersion(),
                row.getOwnerId() == null ? 0L : row.getOwnerId(),
                row.getAggregateType(),
                row.getAggregateId() == null ? 0L : row.getAggregateId(),
                row.getAttempt() == null ? 1 : row.getAttempt(),
                row.getOccurredAt() == null ? java.time.Instant.now() : row.getOccurredAt().toInstant(),
                row.getTraceId(),
                codec.decodePayload(row.getPayload()));
    }

    /** last_error 是给人看的短摘要，超长会撑爆列（outbox_events.last_error 为 VARCHAR(512)）与日志。 */
    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
