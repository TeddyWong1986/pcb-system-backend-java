package com.pcb.leadintelligence.leadgen.service;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskStatus;
import com.pcb.leadintelligence.leadgen.execution.CrawlExecutor;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskResultMapper;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.MessagingProperties;
import com.pcb.leadintelligence.platform.messaging.deadletter.DeadLetterRecorder;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxWriter;
import com.pcb.leadintelligence.platform.messaging.outbox.WorkerIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 采集作业的生命周期（J09，API-04.03／API-04.04）。
 *
 * <h2>创建：任务、幂等与 Outbox 同事务</h2>
 * {@link #create} 在一个 PostgreSQL 事务里写 {@code crawl_tasks} 与 {@code outbox_events}：
 * Kafka 不可用时请求仍然成功（Q-13「写入任务时 Kafka 不可用，恢复后可投递」），
 * 恢复后由发布器重投。反过来「先写库再直接发 Kafka」会在发送失败时留下一个永远没有事件的任务。
 *
 * <h2>执行：抢占 → 执行 → 终态栅栏 → 结果事件</h2>
 * 抢占（{@code FOR UPDATE SKIP LOCKED}）→ 执行器跑一次 → {@code complete} 用
 * {@code WHERE lease_token = ? AND attempt = ? AND cancel_requested_at IS NULL} 落终态：
 * 取消已落库时完成写不进去（取消与完成竞态，取消先落库者胜）；租约过期被接管后旧执行者的
 * 迟到完成同样写不进去（终态不被旧 attempt 覆盖）。成功后在同一事务里追加结果事件，
 * API 侧消费结果事件落 {@code crawl_task_results}（唯一键去重）。
 *
 * <h2>失败：一条 SQL 两种结局</h2>
 * {@code failAndReschedule} 里 {@code CASE WHEN attempt >= max_attempts} 决定退避重排还是死信，
 * 已请求取消的直接落 CANCELLED。判定在 SQL 里而不是先读后写：读到的 attempt 可能已被下一次抢占推进。
 */
@Service
public class CrawlTaskService {

    private static final Logger log = LoggerFactory.getLogger(CrawlTaskService.class);

    private static final int DEFAULT_MAX_ATTEMPTS = 5;

    private final CrawlTaskMapper taskMapper;
    private final CrawlTaskResultMapper resultMapper;
    private final OutboxWriter outboxWriter;
    private final CrawlExecutor executor;
    private final WorkerIdentity workerIdentity;
    private final MessagingProperties properties;
    private final DeadLetterRecorder deadLetters;
    private final TransactionTemplate tx;

    public CrawlTaskService(CrawlTaskMapper taskMapper, CrawlTaskResultMapper resultMapper,
                            OutboxWriter outboxWriter, CrawlExecutor executor,
                            WorkerIdentity workerIdentity, MessagingProperties properties,
                            DeadLetterRecorder deadLetters, TransactionTemplate tx) {
        this.taskMapper = taskMapper;
        this.resultMapper = resultMapper;
        this.outboxWriter = outboxWriter;
        this.executor = executor;
        this.workerIdentity = workerIdentity;
        this.properties = properties;
        this.deadLetters = deadLetters;
        this.tx = tx;
    }

    /**
     * 受理一个采集任务：任务行与命令事件同事务写入。
     *
     * @return 已落库的任务（status=PENDING，等待 Worker 抢占）
     */
    @Transactional
    public CrawlTask create(long ownerId, CreateCrawlTaskRequest request, String traceId) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        CrawlTask task = new CrawlTask();
        task.setId(nextId());
        task.setOwnerId(ownerId);
        task.setTaskName(request.taskName());
        task.setSourceType(request.sourceType());
        task.setKeyword(request.keyword());
        task.setCountryCode(request.countryCode());
        task.setConfig(request.config() == null ? null : request.config());
        task.setStatus(CrawlTaskStatus.PENDING);
        task.setAttempt(0);
        task.setMaxAttempts(request.maxAttempts() == null ? DEFAULT_MAX_ATTEMPTS : request.maxAttempts());
        task.setDueAt(now);
        task.setTotalFound(0);
        task.setImportedCount(0);
        task.setDuplicateCount(0);
        task.setFailedCount(0);
        task.setVersion(0L);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);

        Map<String, Object> command = new LinkedHashMap<>();
        command.put("taskId", task.getId());
        command.put("ownerId", ownerId);
        command.put("taskName", task.getTaskName());
        command.put("sourceType", task.getSourceType());
        command.put("keyword", task.getKeyword());
        command.put("countryCode", task.getCountryCode());
        outboxWriter.append(ownerId, EventContract.AGGREGATE_CRAWL_TASK, task.getId(),
                EventContract.EVENT_CRAWL_COMMAND, EventContract.TOPIC_CRAWL_COMMAND, 1, traceId, command);
        log.info("采集任务已受理 taskId={} owner={} source={}（Outbox 待发布）", task.getId(), ownerId,
                task.getSourceType());
        return task;
    }

    /**
     * 抢占并执行一批到期任务（Worker 调度循环的入口）。
     *
     * @return 本轮实际执行的任务数
     */
    public int tickOnce() {
        MessagingProperties.Job config = properties.getJob();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime leaseUntil = now.plus(config.getLeaseDuration());
        List<CrawlTask> claimed = taskMapper.claimBatch(workerIdentity.id(), UUID.randomUUID().toString(), now, leaseUntil,
                config.getBatchSize());
        if (claimed.isEmpty()) {
            return 0;
        }
        for (CrawlTask task : claimed) {
            executeOne(task);
        }
        log.info("作业批次完成：抢占 {} 条，worker={}", claimed.size(), workerIdentity.id());
        return claimed.size();
    }

    /**
     * 执行一次抢占到的任务。成功路径与失败路径分属两个事务：失败时 {@link #executeOne} 所在事务
     * 已回滚（业务异常要能回滚任务行上的中间状态），退避写回必须另起事务才落库。
     */
    public void executeOne(CrawlTask claimed) {
        try {
            tx.executeWithoutResult(status -> runAttempt(claimed));
        } catch (RuntimeException failure) {
            failAndReschedule(claimed, failure);
        }
    }

    /** 成功路径：执行 → 终态栅栏落库 → 追加结果事件，全部在同一事务。 */
    private void runAttempt(CrawlTask claimed) {
        CrawlExecutor.CrawlOutcome outcome = executor.execute(claimed);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated = taskMapper.complete(claimed.getId(), claimed.getLeaseToken(), claimed.getAttempt(),
                outcome.status(), outcome.totalFound(), outcome.importedCount(), outcome.duplicateCount(),
                outcome.failedCount(), outcome.terminalReason(), now);
        if (updated == 0) {
            // 两种可能：取消已落库（取消优先），或租约已被接管（旧 attempt 迟到）。
            // 都不要再写结果事件：终态由数据库栅栏决定，我们这边的执行已经作废。
            taskMapper.markCancelled(claimed.getId(), claimed.getLeaseToken(), claimed.getAttempt(), now);
            log.warn("作业执行结果未写入终态（取消优先或租约失效）taskId={} attempt={}", claimed.getId(),
                    claimed.getAttempt());
            return;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("taskId", claimed.getId());
        result.put("ownerId", claimed.getOwnerId());
        result.put("attempt", claimed.getAttempt());
        result.put("status", outcome.status());
        result.put("totalFound", outcome.totalFound());
        result.put("importedCount", outcome.importedCount());
        result.put("duplicateCount", outcome.duplicateCount());
        result.put("failedCount", outcome.failedCount());
        result.put("terminalReason", outcome.terminalReason());
        outboxWriter.append(claimed.getOwnerId(), EventContract.AGGREGATE_CRAWL_TASK, claimed.getId(),
                EventContract.EVENT_CRAWL_RESULT, EventContract.TOPIC_CRAWL_RESULT, claimed.getAttempt(),
                null, result);
    }

    /** 失败路径：退避重排或死信（一条 SQL 两种结局），已请求取消的直接落 CANCELLED。 */
    private void failAndReschedule(CrawlTask claimed, RuntimeException failure) {
        MessagingProperties.Job config = properties.getJob();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime nextAttemptAt = now.plus(backoffDelay(claimed.getAttempt(), config));
        int updated = tx.execute(status -> taskMapper.failAndReschedule(claimed.getId(), claimed.getLeaseToken(),
                claimed.getAttempt(), truncate(failure.toString()), "EXECUTION_FAILED", nextAttemptAt, now));
        if (updated == 0) {
            // 租约已被接管：本执行作废，新执行者会自己走失败或成功路径。
            log.warn("作业失败写回时租约已失效 taskId={} attempt={}", claimed.getId(), claimed.getAttempt());
            return;
        }
        if (CrawlTaskStatus.DEAD_LETTER.equals(taskMapper.findById(claimed.getId()).getStatus())) {
            deadLetters.record(claimed.getOwnerId(), "JOB", String.valueOf(claimed.getId()),
                    EventContract.EVENT_CRAWL_RESULT, EventContract.TOPIC_CRAWL_RESULT, claimed.getAttempt(),
                    "MAX_ATTEMPTS", truncate(failure.toString()), Map.of("taskId", claimed.getId()));
            log.error("作业尝试次数耗尽，进死信 taskId={} attempt={}", claimed.getId(), claimed.getAttempt(),
                    failure);
        } else {
            log.warn("作业执行失败，{} 后重试 taskId={} attempt={}", backoffDelay(claimed.getAttempt(), config),
                    claimed.getId(), claimed.getAttempt(), failure);
        }
    }

    /**
     * API 侧消费结果事件：落结果回执。
     *
     * @return true=首次落库；false=同一 (task_id, attempt) 已存在（重复投递或旧 attempt 迟到）
     */
    @Transactional
    public boolean recordResult(long ownerId, long taskId, int attempt, String status, int totalFound,
                                int importedCount, int duplicateCount, int failedCount, String terminalReason,
                                String eventId) {
        int inserted = resultMapper.insertIgnore(nextId(), taskId, ownerId, attempt, status, totalFound,
                importedCount, duplicateCount, failedCount, terminalReason, eventId,
                OffsetDateTime.now(ZoneOffset.UTC));
        return inserted == 1;
    }

    /** 指数退避：base * 2^(attempt-1)，封顶 maxBackoff（与 Outbox 发布器同一口径）。 */
    private static java.time.Duration backoffDelay(int attempt, MessagingProperties.Job config) {
        long baseMillis = config.getBaseBackoff().toMillis();
        int exponent = Math.max(0, Math.min(attempt - 1, 20));
        long capped = Math.min(baseMillis << exponent, config.getMaxBackoff().toMillis());
        return java.time.Duration.ofMillis(capped);
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    /** 与 Inbox／死信一致的随机 63 位 ID：只标识一行，不参与业务排序，避免时钟依赖。 */
    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }

    /** 创建任务的入参（显式 DTO，不直接吃实体）。 */
    public record CreateCrawlTaskRequest(String taskName, String sourceType, String keyword,
                                        String countryCode, String config, Integer maxAttempts) {
        public CreateCrawlTaskRequest {
            if (taskName == null || taskName.isBlank()) {
                throw new IllegalArgumentException("taskName is required");
            }
            if (sourceType == null || sourceType.isBlank()) {
                throw new IllegalArgumentException("sourceType is required");
            }
        }
    }
}
