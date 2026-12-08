package com.pcb.leadintelligence.platform.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * 幂等写入的事务边界（API-CONTRACT.md §6 / Q-09）。
 *
 * <p>流程：
 * <ol>
 *   <li>{@link IdempotencyStore#claim} 认领幂等键：同键同体返回已存结果（重放），
 *       同键异体抛 {@code IDEMPOTENCY_CONFLICT}，并发同键同体抛 {@code IDEMPOTENCY_IN_PROGRESS}；</li>
 *   <li>执行业务动作 {@code action}，动作内写入的业务记录与 {@link IdempotencyStore#complete}
 *       在同一事务提交——业务成功则幂等记录 COMPLETED，业务失败则两者一起回滚，不留半写；</li>
 *   <li>动作抛任何 {@link RuntimeException} 时，业务事务回滚后另起事务把幂等记录标 FAILED，
 *       同键同体重试可以重新认领执行。</li>
 * </ol>
 *
 * <p>调用方负责把请求体规范化为稳定 JSON 后计算指纹，避免等价请求误判冲突。
 */
@Component
public class IdempotentWriter {

    private final IdempotencyStore store;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;

    public IdempotentWriter(IdempotencyStore store, TransactionTemplate tx, ObjectMapper objectMapper) {
        this.store = store;
        this.tx = tx;
        this.objectMapper = objectMapper;
    }

    /**
     * 幂等执行业务动作。
     *
     * @param key        幂等作用域（ownerId + operationId + 客户端 key）
     * @param method     HTTP 方法（写入指纹与审计）
     * @param path       API 路径（写入指纹与审计）
     * @param body       规范化后的请求体（参与指纹计算）
     * @param resultType 动作结果的类型（重放时按它把 JSONB 响应体还原）
     * @param action     业务动作：必须只写库，抛异常即整体回滚
     * @return 首次执行的动作结果；重放时返回 {@code COMPLETED} 时存的同一结果
     */
    public <T> T execute(IdempotencyKey key, String method, String path, String body, Class<T> resultType,
                         Supplier<T> action) {
        String fingerprint = RequestFingerprint.of(method, path, body);
        Optional<IdempotencyStore.StoredResult> replay = store.claim(key, fingerprint, method, path);
        if (replay.isPresent()) {
            try {
                return objectMapper.readValue(replay.get().responseBody(), resultType);
            } catch (com.fasterxml.jackson.core.JsonProcessingException corrupt) {
                throw new com.pcb.leadintelligence.platform.error.BusinessException(
                        com.pcb.leadintelligence.platform.error.ErrorKey.INTERNAL_ERROR,
                        "Stored idempotency response is unreadable");
            }
        }
        try {
            T result = tx.execute(status -> {
                T value = action.get();
                store.complete(key, 200, value);
                return value;
            });
            return result;
        } catch (RuntimeException failure) {
            store.fail(key);
            throw failure;
        }
    }
}
