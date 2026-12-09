package com.pcb.leadintelligence.platform.messaging.inbox;

import com.pcb.leadintelligence.platform.messaging.EventCodec;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.MessagingProperties;
import com.pcb.leadintelligence.platform.messaging.deadletter.DeadLetterRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * 消费端去重与「提交后确认」（J09，API-04.03）。
 *
 * <p>一次消费的顺序不可交换：
 * <ol>
 *   <li><b>认领</b>：独立短事务里插 Inbox 行（PROCESSING）。唯一键撞车说明重复投递，直接返回 {@link Outcome#DUPLICATE}，
 *       调用方确认 offset 即可——<b>不</b>重跑业务；</li>
 *   <li><b>业务 + 完成标记</b>：同一事务里执行业务动作并置 DONE。业务回滚时 Inbox 行也回滚到……不，是保留
 *       PROCESSING 行（见下），因此这里把「业务失败」与「认领失败」分开处理；</li>
 *   <li><b>确认 offset</b>：只有事务提交成功后才由监听器容器确认。顺序反了就是「已确认但业务没落库」的丢事件。</li>
 * </ol>
 *
 * <p><b>为什么失败时 Inbox 行留在 PROCESSING</b>：如果失败也回滚掉整行，那么「重投」就等于「从头再来」，
 * 重试次数无处累计，坏消息会无限循环。所以失败路径另起事务把该行标 FAILED（累加 attempt），
 * 达到上限置 DEAD_LETTER 并写死信表。
 */
@Component
public class InboxGuard {

    private static final Logger log = LoggerFactory.getLogger(InboxGuard.class);

    private final InboxRecordMapper mapper;
    private final EventCodec codec;
    private final MessagingProperties properties;
    private final TransactionTemplate tx;
    private final DeadLetterRecorder deadLetters;

    public InboxGuard(InboxRecordMapper mapper, EventCodec codec, MessagingProperties properties,
                      TransactionTemplate tx, DeadLetterRecorder deadLetters) {
        this.mapper = mapper;
        this.codec = codec;
        this.properties = properties;
        this.tx = tx;
        this.deadLetters = deadLetters;
    }

    /** 消费结果：调用方据此决定确认还是抛出让容器重投。 */
    public enum Outcome {
        /** 首次处理且业务已提交 → 确认 offset。 */
        PROCESSED,
        /** 重复投递，业务未执行 → 确认 offset（不重跑）。 */
        DUPLICATE,
        /** 业务键已被别的消息 ID 处理过 → 确认 offset（不重跑）。 */
        SUPERSEDED,
        /** 已超重试上限，进死信 → 确认 offset（否则会永远卡住分区）。 */
        DEAD_LETTERED
    }

    /**
     * 幂等消费一条消息。
     *
     * @param consumerGroup 消费组（Inbox 唯一键第一段）
     * @param topic         来源 topic
     * @param partition     分区号，可为 null（非 Kafka 来源）
     * @param offset        偏移，可为 null
     * @param envelope      已解析的封套
     * @param businessKey   业务键：同一业务结果的不同消息 ID 用它拦截
     * @param action        业务动作：<b>只写库</b>，抛异常即整体回滚并计一次失败
     */
    public Outcome consume(String consumerGroup, String topic, Integer partition, Long offset,
                           EventEnvelope envelope, String businessKey, Runnable action) {
        String payloadHash = codec.payloadHash(envelope);
        // Mapper 的 event_id 列按字符串绑定（PG uuid 列接受 UUID 文本），封套侧保持 UUID 类型。
        String eventId = envelope.eventId().toString();
        // 业务键去重必须在认领之前：认领会插入一行，之后再看「别的消息 ID 是否已 DONE」仍成立，
        // 但那时已经白跑了一次业务。先查更省。
        if (mapper.countDoneByBusinessKey(consumerGroup, businessKey, eventId) > 0) {
            log.info("Inbox 业务键已处理，跳过 topic={} eventId={} businessKey={}", topic, eventId,
                    businessKey);
            return Outcome.SUPERSEDED;
        }
        boolean claimed = Boolean.TRUE.equals(tx.execute(status -> mapper.claim(
                nextId(), consumerGroup, eventId, topic, partition, offset,
                businessKey, payloadHash, now()) == 1));
        if (!claimed) {
            InboxRecord existing = mapper.find(consumerGroup, eventId);
            if (existing != null && "DEAD_LETTER".equals(existing.getStatus())) {
                // 已死信的消息被重投：不再重跑，避免「死信后又成功一次」的语义混乱。
                return Outcome.DEAD_LETTERED;
            }
            log.info("Inbox 重复投递，跳过 topic={} eventId={}", topic, eventId);
            return Outcome.DUPLICATE;
        }
        try {
            tx.executeWithoutResult(status -> {
                action.run();
                mapper.markDone(consumerGroup, eventId, now());
            });
            return Outcome.PROCESSED;
        } catch (RuntimeException failure) {
            recordFailure(consumerGroup, topic, envelope, businessKey, failure);
            throw failure;
        }
    }

    /**
     * 失败留痕：独立事务写回 FAILED / DEAD_LETTER，并同步写死信表。
     *
     * <p>独立事务是必须的——业务事务已经回滚，复用它写什么都不会落库。
     */
    private void recordFailure(String consumerGroup, String topic, EventEnvelope envelope, String businessKey,
                               RuntimeException failure) {
        MessagingProperties.Inbox config = properties.getInbox();
        String eventId = envelope.eventId().toString();
        int maxAttempts = config.getMaxAttempts();
        String error = truncate(failure.toString());
        try {
            Integer attempts = tx.execute(status -> {
                mapper.markFailed(consumerGroup, eventId, error, maxAttempts);
                InboxRecord row = mapper.find(consumerGroup, eventId);
                return row == null ? null : row.getAttempt();
            });
            if (attempts != null && attempts >= maxAttempts) {
                deadLetters.record(envelope.ownerId(), "INBOX", eventId, envelope.eventType(),
                        topic, attempts, "MAX_ATTEMPTS", error, envelope.payload());
                log.error("Inbox 消费超过上限，转死信 eventId={} type={} attempts={}", eventId,
                        envelope.eventType(), attempts, failure);
            } else {
                log.warn("Inbox 消费失败，等待重投 eventId={} attempt={} businessKey={}", eventId,
                        attempts, businessKey, failure);
            }
        } catch (RuntimeException recording) {
            // 留痕本身失败：让原异常继续上抛，容器会重投；这里只记录，不掩盖业务错误。
            log.error("Inbox 失败留痕未写入 eventId={}", eventId, recording);
        }
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static long nextId() {
        // Inbox 主键只用于唯一标识一行，不参与业务排序；用雪花式 ID 会引入时钟依赖，这里用随机 63 位。
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
