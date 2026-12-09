package com.pcb.leadintelligence.platform.messaging.deadletter;

import com.pcb.leadintelligence.platform.messaging.EventCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

/**
 * 死信留档（J09，API-04.03／API-04.04）。
 *
 * <p>三条链路（Outbox / 作业 / Inbox）在放弃重试时都要走这里，而不是各写各的 SQL：
 * 死信的价值在于<b>口径统一</b>——同一套字段（谁、哪条、试了几次、为什么）才能被同一套查询和告警消费。
 *
 * <p><b>为什么死信写失败不影响主流程</b>：原行已经是终态（DEAD_LETTER），留档只是附加证据；
 * 若因为留档失败把异常抛回消费循环，只会让一条已经放弃的消息继续占用分区。因此这里捕获异常并记日志，
 * 让 {@code dead_letter_events} 与源表状态不一致时至少能在日志里找到痕迹。
 */
@Component
public class DeadLetterRecorder {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterRecorder.class);

    /** 载荷留档上限：死信表不是归档库，超长载荷只留摘要。 */
    private static final int MAX_PAYLOAD_CHARS = 8000;

    private final DeadLetterEventMapper mapper;
    private final EventCodec codec;

    public DeadLetterRecorder(DeadLetterEventMapper mapper, EventCodec codec) {
        this.mapper = mapper;
        this.codec = codec;
    }

    /**
     * 记录一条死信。
     *
     * @param ownerId    归属 Owner，未知可为 null
     * @param sourceType OUTBOX / JOB / INBOX
     * @param sourceId   原始行标识（事件 ID、作业 ID 字符串等）
     * @param eventType  事件类型，可为 null（作业链路没有事件类型）
     * @param topic      来源 topic，可为 null
     * @param attempts   已尝试次数（数据库约束要求 >= 1）
     * @param reason     终态原因（MAX_ATTEMPTS 等），便于按原因聚合告警
     * @param lastError  最后一次错误摘要
     * @param payload    载荷快照，可为 null
     */
    public void record(Long ownerId, String sourceType, String sourceId, String eventType, String topic,
                       int attempts, String reason, String lastError, Object payload) {
        try {
            DeadLetterEvent row = new DeadLetterEvent();
            row.setId(nextId());
            row.setOwnerId(ownerId);
            row.setSourceType(sourceType);
            row.setSourceId(sourceId);
            row.setEventType(eventType);
            row.setTopic(topic);
            row.setAttempts(Math.max(1, attempts));
            row.setReason(reason);
            row.setLastError(truncate(lastError, 500));
            row.setPayload(toJson(payload));
            row.setOccurredAt(OffsetDateTime.now(ZoneOffset.UTC));
            mapper.insert(row);
        } catch (RuntimeException failure) {
            log.error("死信留档失败（源状态已终态）sourceType={} sourceId={} reason={}", sourceType, sourceId, reason,
                    failure);
        }
    }

    /** 事件载荷（Map）写死信：统一走编解码器，保证与 Outbox 里那份文本同形。 */
    private String toJson(Object payload) {
        if (payload == null) {
            return null;
        }
        String json;
        if (payload instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) map;
            json = codec.encodePayload(typed);
        } else if (payload instanceof String text) {
            json = text;
        } else {
            json = codec.encodePayload(Map.of("value", payload));
        }
        return truncate(json, MAX_PAYLOAD_CHARS);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** 与 Inbox 一致：主键只标识一行，不参与业务排序，避免引入时钟依赖。 */
    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
