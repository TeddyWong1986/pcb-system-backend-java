package com.pcb.leadintelligence.platform.persistence;

/**
 * 幂等作用域键（API-CONTRACT.md §6）。
 *
 * <p>作用域三元组 {@code (ownerId, operationId, key)} 唯一确定一条幂等记录：
 * {@code ownerId} 保证跨 Owner 隔离，{@code operationId} 区分同一资源的不同操作
 * （如 create / update），{@code key} 是客户端提供的 {@code Idempotency-Key}。
 */
public record IdempotencyKey(Long ownerId, String operationId, String key) {

    public IdempotencyKey {
        if (ownerId == null || operationId == null || key == null || key.isBlank()) {
            throw new IllegalArgumentException("幂等键必须包含 ownerId、operationId 与非空 key");
        }
    }
}
