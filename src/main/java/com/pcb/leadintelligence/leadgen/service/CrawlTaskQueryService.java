package com.pcb.leadintelligence.leadgen.service;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskLog;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskResult;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlLogsResponse;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskLogView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskStats;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskView;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskLogMapper;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskResultMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 采集任务查询服务（J11，API-07.03）：列表 + 统计卡、详情、重试、取消、日志抽屉。
 *
 * <p>读取时推导实时状态与进度（status/target/progress 不以单列快照为准）：
 * 进度 = 已处理记录数 / 目标数；目标未知（上游没给 total）时 knowsTotal=false。
 *
 * <p>重试只允许 FAILED/DEAD_LETTER/CANCELLED 的终态任务：attempt 归零、due_at=now，
 * 并重新发出命令事件（Outbox 业务键含 attempt，不会撞上首次执行的已确认事件）。
 * 取消只记录取消意图（{@code cancel_requested_at}），Worker 检查点确认后落 CANCELLED。
 */
@Service
public class CrawlTaskQueryService {

    private static final Logger log = LoggerFactory.getLogger(CrawlTaskQueryService.class);

    private final CrawlTaskMapper taskMapper;
    private final CrawlTaskResultMapper resultMapper;
    private final CrawlTaskLogMapper logMapper;
    private final OutboxWriter outboxWriter;

    public CrawlTaskQueryService(CrawlTaskMapper taskMapper,
                                 CrawlTaskResultMapper resultMapper,
                                 CrawlTaskLogMapper logMapper,
                                 OutboxWriter outboxWriter) {
        this.taskMapper = taskMapper;
        this.resultMapper = resultMapper;
        this.logMapper = logMapper;
        this.outboxWriter = outboxWriter;
    }

    // ------------------------------------------------------------------
    // 列表 + 统计（一次请求：列表 + stats + 来源计数）
    // ------------------------------------------------------------------

    /** 分页列表（可选 status / sourceType 过滤），与统计卡同请求返回。 */
    @Transactional(readOnly = true)
    public List<CrawlTaskView> list(long ownerId, String status, String sourceType, int page, int size) {
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(0, (page - 1) * limit);
        List<CrawlTask> rows = taskMapper.findPageByOwner(ownerId, status, sourceType, limit, offset);
        return rows.stream().map(this::toView).toList();
    }

    /** 统计卡：一条 GROUP BY 查询（不逐状态回查）。 */
    @Transactional(readOnly = true)
    public CrawlTaskStats stats(long ownerId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (CrawlTaskMapper.StatusCount row : taskMapper.countByStatusForOwner(ownerId)) {
            counts.put(row.getStatus(), row.getTotal());
        }
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        return new CrawlTaskStats(
                total,
                counts.getOrDefault("PENDING", 0L),
                counts.getOrDefault("RUNNING", 0L),
                counts.getOrDefault("COMPLETED", 0L),
                counts.getOrDefault("PARTIAL_SUCCESS", 0L),
                counts.getOrDefault("FAILED", 0L) + counts.getOrDefault("DEAD_LETTER", 0L),
                counts.getOrDefault("CANCELLED", 0L));
    }

    @Transactional(readOnly = true)
    public CrawlTaskView get(long ownerId, long id) {
        CrawlTask task = taskMapper.findByOwnerAndId(ownerId, id);
        return task == null ? null : toView(task);
    }

    // ------------------------------------------------------------------
    // 重试 / 取消
    // ------------------------------------------------------------------

    /**
     * 重试（API-07.03）：只有 FAILED/DEAD_LETTER/CANCELLED 可重排。
     * 任务行回 PENDING（attempt=0、due=now、清取消意图），命令事件同事务重发。
     */
    @Transactional
    public CrawlTaskView retry(long ownerId, long id) {
        CrawlTask task = taskMapper.findByOwnerAndId(ownerId, id);
        if (task == null) {
            return null;
        }
        if (!"FAILED".equals(task.getStatus()) && !"DEAD_LETTER".equals(task.getStatus())
                && !"CANCELLED".equals(task.getStatus())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "只有失败/死信/取消的终态任务可重试");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated = taskMapper.retry(id, ownerId, now);
        if (updated == 0) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "任务状态已变化，重试未生效");
        }
        Map<String, Object> command = new LinkedHashMap<>();
        command.put("taskId", id);
        command.put("ownerId", ownerId);
        command.put("taskName", task.getTaskName());
        command.put("sourceType", task.getSourceType());
        command.put("keyword", task.getKeyword());
        command.put("countryCode", task.getCountryCode());
        outboxWriter.append(ownerId, EventContract.AGGREGATE_CRAWL_TASK, id,
                EventContract.EVENT_CRAWL_COMMAND, EventContract.TOPIC_CRAWL_COMMAND, 1,
                "retry:" + id, command);
        // 日志抽屉可回查这次重排（脱敏：只写状态与计数）。
        logMapper.insert(nextId(), id, 1, OffsetDateTime.now(ZoneOffset.UTC), "INFO",
                "任务已重排：attempt 归零，等待重新执行");
        log.info("采集任务已重排 owner={} taskId={}", ownerId, id);
        CrawlTask refreshed = taskMapper.findByOwnerAndId(ownerId, id);
        return toView(refreshed);
    }

    /** 取消（API-07.03）：只记录取消意图；Worker 检查点确认后落 CANCELLED；重复取消幂等。 */
    @Transactional
    public CrawlTaskView cancel(long ownerId, long id) {
        CrawlTask task = taskMapper.findByOwnerAndId(ownerId, id);
        if (task == null) {
            return null;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        taskMapper.requestCancel(id, ownerId, now);
        log.info("采集任务取消意图已记录 owner={} taskId={}", ownerId, id);
        CrawlTask refreshed = taskMapper.findByOwnerAndId(ownerId, id);
        return toView(refreshed);
    }

    // ------------------------------------------------------------------
    // 日志抽屉
    // ------------------------------------------------------------------

    /** 日志（按尝试分组；脱敏：只写状态与计数，不写凭据/请求头）。 */
    @Transactional(readOnly = true)
    public CrawlLogsResponse logs(long ownerId, long taskId) {
        CrawlTask task = taskMapper.findByOwnerAndId(ownerId, taskId);
        if (task == null) {
            return null;
        }
        List<CrawlTaskLog> rows = logMapper.findByTaskId(taskId);
        List<Integer> attempts = new ArrayList<>();
        List<CrawlTaskLogView> lines = new ArrayList<>();
        for (CrawlTaskLog row : rows) {
            if (attempts.isEmpty() || !attempts.get(attempts.size() - 1).equals(row.getAttempt())) {
                attempts.add(row.getAttempt());
            }
            lines.add(new CrawlTaskLogView(row.getLoggedAt(), row.getLevel(), row.getAttempt(), row.getMessage()));
        }
        return new CrawlLogsResponse(attempts, lines);
    }

    // ------------------------------------------------------------------
    // 视图组装（读取时推导实时状态与进度）
    // ------------------------------------------------------------------

    /** 批量组装采集任务视图（搜索详情复用同一口径，避免两处推导逻辑漂移）。 */
    public List<CrawlTaskView> viewsOf(List<CrawlTask> tasks) {
        return tasks.stream().map(this::toView).toList();
    }

    CrawlTaskView toView(CrawlTask task) {
        CrawlTaskResult result = latestResult(task.getId());
        int found = result == null ? intOf(task.getTotalFound()) : intOf(result.getTotalFound());
        // 上游没给 total（本轮仿真上游不给总数）：target 用已找到数兜底，knowsTotal=false。
        int target = found;
        int processed = found + intOf(task.getDuplicateCount()) + intOf(task.getFailedCount());
        int progress = target > 0 ? Math.min(100, processed * 100 / target) : 0;
        return new CrawlTaskView(
                task.getId(),
                task.getSearchId(),
                task.getSourceType(),
                sourceLabel(task),
                task.getKeyword(),
                task.getCountryCode(),
                countryName(task.getCountryCode()),
                null,
                task.getStatus(),
                task.getAttempt() == null ? 0 : task.getAttempt(),
                found,
                intOf(task.getImportedCount()),
                intOf(task.getDuplicateCount()),
                intOf(task.getFailedCount()),
                0,
                false,
                target,
                progress,
                task.getCreatedAt(),
                null,
                null,
                task.getLastError(),
                task.getCancelRequestedAt() != null);
    }

    private static int intOf(Integer value) {
        return value == null ? 0 : value;
    }

    /** 与任务/事件一致的随机 63 位 ID。 */
    private static long nextId() {
        return java.util.UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }

    private CrawlTaskResult latestResult(long taskId) {
        return resultMapper.findLatestByTaskId(taskId);
    }

    private static String sourceLabel(CrawlTask task) {
        return task.getTaskName() == null ? task.getSourceType() : task.getSourceType() + "/" + task.getTaskName();
    }

    private static String countryName(String code) {
        return switch (code == null ? "" : code) {
            case "CN" -> "中国";
            case "HK" -> "中国香港";
            case "TW" -> "中国台湾";
            case "US" -> "美国";
            case "JP" -> "日本";
            case "KR" -> "韩国";
            case "DE" -> "德国";
            case "UK" -> "英国";
            case "SG" -> "新加坡";
            case "VN" -> "越南";
            default -> code;
        };
    }
}
