package com.pcb.leadintelligence.platform.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 冻结的事件封套（J09，API-04.03）。
 *
 * <p>字段集合来自 {@code BACKEND-DEPLOYMENT.md}：{@code eventId, eventType, schemaVersion, ownerId,
 * aggregateId, attempt, occurredAt, traceId, payload}。payload 保持 {@code Map} 而不是强类型：
 * 封套是所有事件共用的传输契约，业务字段的强类型在各事件的 payload 记录里，
 * 序列化由 {@link EventCodec} 统一做，避免每个事件各写一套。
 *
 * <p>{@code traceId} 承载 {@code X-Request-Id}（API-CONTRACT.md §1.1 要求异步事件可追溯关联 ID），
 * 允许为空——Worker 自己发起的重投没有上游请求。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        long ownerId,
        String aggregateType,
        long aggregateId,
        int attempt,
        Instant occurredAt,
        String traceId,
        Map<String, Object> payload) {

    /** 校验封套自洽性：反序列化后的第一道闸门，坏消息不进入业务分派。 */
    public EventEnvelope {
        if (eventId == null) {
            throw new IllegalArgumentException("eventId is required");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType is required");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
        if (aggregateType == null || aggregateType.isBlank()) {
            throw new IllegalArgumentException("aggregateType is required");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be >= 1");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        // LinkedHashMap 而不是 Map.copyOf：payload 允许 null 值（如尚未产生终态原因的结果事件），
        // Map.copyOf 会因 null 值直接抛 NPE，把合法的「字段为空」变成消息构造失败。
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }
}
