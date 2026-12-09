package com.pcb.leadintelligence.platform.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * 事件封套的编解码与指纹（J09，API-04.03）。
 *
 * <p>为什么编解码要独立成组件：Outbox 表里存的是<b>列</b>（event_id / event_type / topic / payload …），
 * Kafka 上传的是<b>封套 JSON</b>。两者必须由同一处生成，否则「库里一份、线上另一份」的漂移只会在
 * 消费端解析失败时才暴露。发布器从列重建封套、消费端从封套还原，中间只有这一个转换点。
 *
 * <p>{@code payloadHash} 用于 Inbox 的载荷指纹：同一 eventId 重投时载荷必须完全一致，
 * 不一致说明生产端违约（复用了 eventId），此时应进死信而不是静默丢弃——这是唯一能发现
 * 「事件 ID 复用」的手段。指纹按<b>键序归一化</b>的 JSON 计算，否则 Map 的迭代顺序会让同一载荷算出不同哈希。
 */
@Component
public class EventCodec {

    private final ObjectMapper mapper;

    /** 键序归一的规范化序列化器：只服务指纹，不参与对外传输。 */
    private final ObjectMapper canonicalMapper;

    public EventCodec(ObjectMapper mapper) {
        this.mapper = mapper;
        this.canonicalMapper = JsonMapper.builder()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .build();
    }

    /** 封套 → Kafka 消息体。 */
    public String encode(EventEnvelope envelope) {
        try {
            return mapper.writeValueAsString(envelope);
        } catch (JsonProcessingException failure) {
            // 封套只含 UUID/字符串/Map，序列化失败属于程序缺陷，不能当成业务失败吞掉。
            throw new IllegalStateException("Event envelope is not serializable: " + envelope.eventId(), failure);
        }
    }

    /**
     * Kafka 消息体 → 封套。
     *
     * @throws IllegalArgumentException 消息不是合法封套；调用方应进死信，而不是反复重投一条永远解析不了的消息
     */
    public EventEnvelope decode(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Empty event payload");
        }
        try {
            return mapper.readValue(json, EventEnvelope.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Unreadable event envelope: " + failure.getOriginalMessage(), failure);
        }
    }

    /**
     * 载荷 → JSON 文本（写入 Outbox 的 {@code payload} 列）。
     *
     * <p>只序列化 payload 而不是整个封套：封套字段已经是表里的列，两处各存一份就会出现「列与 JSON 不一致」，
     * 而发布器只认列。这样 Outbox 表里看到的就是业务载荷本身，封套由发布器从列重建。
     */
    public String encodePayload(Map<String, Object> payload) {
        try {
            return mapper.writeValueAsString(payload == null ? Map.of() : payload);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Event payload is not serializable", failure);
        }
    }

    /** 载荷 JSON 文本 → Map（发布器重建封套时用）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> decodePayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, Map.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Unreadable event payload: " + failure.getOriginalMessage(), failure);
        }
    }

    /** 载荷指纹：SHA-256(规范化 JSON(payload))，十六进制小写。 */
    public String payloadHash(EventEnvelope envelope) {
        try {
            byte[] normalized = canonicalMapper.writeValueAsString(envelope.payload())
                    .getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Event payload is not serializable: " + envelope.eventId(), failure);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
