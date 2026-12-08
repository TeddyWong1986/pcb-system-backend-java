package com.pcb.leadintelligence.platform.persistence;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.IdempotencyRecord;
import com.pcb.leadintelligence.platform.persistence.mapper.IdempotencyRecordMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * 幂等记录存取：认领（claim）与结算（complete/fail）各自独立事务。
 *
 * <p>事务边界（API-CONTRACT.md §6）：
 * <ul>
 *   <li>{@link #claim} 先单独提交 IN_PROGRESS 记录——并发同键请求能读到已提交的
 *       IN_PROGRESS，从而返回 {@code IDEMPOTENCY_IN_PROGRESS}（409），而不是互相阻塞；</li>
 *   <li>业务写入与 {@link #complete} 在同一事务提交，任一失败整体回滚，不留半写；</li>
 *   <li>{@link #fail} 在业务事务回滚之后另起事务标记 FAILED，同键同体重试可重新认领。</li>
 * </ul>
 */
@Repository
public class IdempotencyStore {

    /** 重试窗口：至少 72 小时（API-CONTRACT.md §6）。 */
    private static final long RETRY_WINDOW_HOURS = 72;

    /** 并发竞争者回滚后重新认领的有限重试次数。 */
    private static final int CLAIM_ATTEMPTS = 3;

    private final IdempotencyRecordMapper mapper;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;

    public IdempotencyStore(IdempotencyRecordMapper mapper, TransactionTemplate tx, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.tx = tx;
        this.objectMapper = objectMapper;
    }

    /**
     * 认领幂等键。返回非空表示该键已有 COMPLETED 结果，调用方应直接重放该结果；
     * 返回空表示认领成功，调用方应执行业务动作后调用 {@link #complete}。
     *
     * @throws BusinessException {@code IDEMPOTENCY_CONFLICT}（同键异体）或 {@code IDEMPOTENCY_IN_PROGRESS}（同键同体且上一请求仍在进行）
     */
    public Optional<StoredResult> claim(IdempotencyKey key, String fingerprint, String method, String path) {
        DuplicateKeyException lastConflict = null;
        for (int attempt = 1; attempt <= CLAIM_ATTEMPTS; attempt++) {
            try {
                return tx.execute(status -> {
                    mapper.insert(newRecord(key, fingerprint, method, path, "IN_PROGRESS"));
                    return Optional.<StoredResult>empty();
                });
            } catch (DuplicateKeyException conflict) {
                lastConflict = conflict;
                Outcome outcome = existingOutcome(key, fingerprint, method, path);
                switch (outcome.type()) {
                    case REPLAY -> {
                        return outcome.stored();
                    }
                    case CONFLICT -> throw new BusinessException(ErrorKey.IDEMPOTENCY_CONFLICT,
                            "Idempotency-Key was already used with a different request body");
                    case IN_PROGRESS -> throw new BusinessException(ErrorKey.IDEMPOTENCY_IN_PROGRESS,
                            "A request with this Idempotency-Key is still in progress");
                    case RECLAIMED -> {
                        // FAILED 记录已重置为 IN_PROGRESS：认领完成，无需重新插入。
                        return Optional.<StoredResult>empty();
                    }
                    case ABSENT -> {
                        // 并发竞争者已回滚（记录随其事务消失）：下一轮重新认领。
                    }
                }
            }
        }
        throw new BusinessException(ErrorKey.IDEMPOTENCY_IN_PROGRESS,
                "Could not claim Idempotency-Key after concurrent contention", null, lastConflict);
    }

    private Outcome existingOutcome(IdempotencyKey key, String fingerprint, String method, String path) {
        IdempotencyRecord existing = findByScope(key);
        if (existing == null) {
            return Outcome.absent();
        }
        if (!fingerprint.equals(existing.getRequestFingerprint())) {
            return Outcome.conflict();
        }
        return switch (existing.getStatus()) {
            case "IN_PROGRESS" -> Outcome.inProgress();
            case "FAILED" -> {
                mapper.update(null, new LambdaUpdateWrapper<IdempotencyRecord>()
                        .eq(IdempotencyRecord::getOwnerId, key.ownerId())
                        .eq(IdempotencyRecord::getOperationId, key.operationId())
                        .eq(IdempotencyRecord::getIdempotencyKey, key.key())
                        .eq(IdempotencyRecord::getStatus, "FAILED")
                        .set(IdempotencyRecord::getStatus, "IN_PROGRESS")
                        .set(IdempotencyRecord::getExpiresAt, OffsetDateTime.now().plus(RETRY_WINDOW_HOURS, ChronoUnit.HOURS)));
                yield Outcome.reclaimed();
            }
            default -> Outcome.replay(new StoredResult(existing.getResponseStatus(), existing.getResponseBody()));
        };
    }

    private enum OutcomeType { REPLAY, CONFLICT, IN_PROGRESS, RECLAIMED, ABSENT }

    private record Outcome(OutcomeType type, Optional<StoredResult> stored) {

        private static Outcome replay(StoredResult stored) {
            return new Outcome(OutcomeType.REPLAY, Optional.of(stored));
        }

        private static Outcome conflict() {
            return new Outcome(OutcomeType.CONFLICT, Optional.empty());
        }

        private static Outcome inProgress() {
            return new Outcome(OutcomeType.IN_PROGRESS, Optional.empty());
        }

        private static Outcome reclaimed() {
            return new Outcome(OutcomeType.RECLAIMED, Optional.empty());
        }

        private static Outcome absent() {
            return new Outcome(OutcomeType.ABSENT, Optional.empty());
        }
    }

    /**
     * 结算：业务动作成功后，把幂等记录置 COMPLETED 并落响应体。必须在业务事务内调用。
     */
    public void complete(IdempotencyKey key, int responseStatus, Object responseBody) {
        // JSONB 列必须显式 CAST（见 IdempotencyRecordMapper#complete 注释）。
        mapper.complete(key.ownerId(), key.operationId(), key.key(), responseStatus, serialize(responseBody));
    }

    /**
     * 序列化失败按内部错误处理：complete 在业务事务内调用，抛出的运行时异常
     * 会让业务写入与幂等记录一起回滚，不留半写。
     */
    private String serialize(Object responseBody) {
        try {
            return objectMapper.writeValueAsString(responseBody);
        } catch (com.fasterxml.jackson.core.JsonProcessingException notSerializable) {
            throw new BusinessException(ErrorKey.INTERNAL_ERROR, "Idempotency response is not serializable");
        }
    }

    /**
     * 失败结算：业务事务回滚后另起事务标记 FAILED，允许同键同体重试。
     */
    public void fail(IdempotencyKey key) {
        tx.executeWithoutResult(status -> mapper.update(null, new LambdaUpdateWrapper<IdempotencyRecord>()
                .eq(IdempotencyRecord::getOwnerId, key.ownerId())
                .eq(IdempotencyRecord::getOperationId, key.operationId())
                .eq(IdempotencyRecord::getIdempotencyKey, key.key())
                .eq(IdempotencyRecord::getStatus, "IN_PROGRESS")
                .set(IdempotencyRecord::getStatus, "FAILED")));
    }

    private IdempotencyRecord newRecord(IdempotencyKey key, String fingerprint, String method, String path, String status) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.setOwnerId(key.ownerId());
        record.setOperationId(key.operationId());
        record.setIdempotencyKey(key.key());
        record.setMethod(method);
        record.setPath(path);
        record.setRequestFingerprint(fingerprint);
        record.setStatus(status);
        record.setExpiresAt(OffsetDateTime.now().plus(RETRY_WINDOW_HOURS, ChronoUnit.HOURS));
        return record;
    }

    private IdempotencyRecord findByScope(IdempotencyKey key) {
        return mapper.selectOne(new LambdaQueryWrapper<IdempotencyRecord>()
                .eq(IdempotencyRecord::getOwnerId, key.ownerId())
                .eq(IdempotencyRecord::getOperationId, key.operationId())
                .eq(IdempotencyRecord::getIdempotencyKey, key.key()));
    }

    /** 已存结果：HTTP 状态与响应体（重放时原样返回）。 */
    public record StoredResult(Integer responseStatus, String responseBody) {
    }
}
