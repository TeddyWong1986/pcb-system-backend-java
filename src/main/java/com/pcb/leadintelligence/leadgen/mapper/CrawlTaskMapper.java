package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * {@code crawl_tasks} 的写路径。
 *
 * <p>全部并发语义都压在单条带条件的 UPDATE 上：抢占用 {@code FOR UPDATE SKIP LOCKED} 选行，
 * 完成/失败/取消都用 {@code WHERE lease_token = ? AND attempt = ?} 做栅栏。这样「取消与完成竞态」
 * 和「旧 attempt 结果覆盖终态」两条规则不需要任何应用层锁：数据库行锁的胜负就是业务结果的胜负。
 *
 * <p>{@code RETURNING} 只回传调用方需要判断的列，避免整行再读一次——读回来的可能已经是别人的状态。
 */
@Mapper
public interface CrawlTaskMapper extends BaseMapper<CrawlTask> {

    /**
     * 抢占一批到期任务。
     *
     * <p>{@code attempt = attempt + 1} 与租约写入在同一条 UPDATE 里：抢占者拿到的 attempt 就是
     * 它这一次执行的编号，后续完成/失败都拿它当栅栏。租约未过期（{@code lease_expires_at >= now}）
     * 的行不抢——{@code SKIP LOCKED} 只解决行锁争用，「别人正在跑」是业务判断。
     *
     * <p>这里刻意<b>不</b>排除 {@code cancel_requested_at} 非空的行：执行者崩溃后留下的「已请求取消
     * 但仍 RUNNING」必须还能被重新抢到，否则那条任务会永久卡在 RUNNING。抢到后由执行者立刻收尾成
     * CANCELLED（见 {@link #markCancelled}）。
     */
    @Select("""
            WITH claimed AS (
                SELECT id
                FROM crawl_tasks
                WHERE status IN ('PENDING', 'RUNNING')
                  AND due_at <= #{now}
                  AND (lease_expires_at IS NULL OR lease_expires_at < #{now})
                ORDER BY due_at, id
                LIMIT #{batchSize}
                FOR UPDATE SKIP LOCKED
            )
            UPDATE crawl_tasks t
               SET status = 'RUNNING',
                   attempt = t.attempt + 1,
                   lease_owner = #{leaseOwner},
                   lease_token = CAST(#{leaseToken} AS uuid),
                   lease_expires_at = #{leaseUntil},
                   updated_at = #{now},
                   version = t.version + 1
             FROM claimed
            WHERE t.id = claimed.id
            RETURNING t.id, t.owner_id, t.task_name, t.source_type, t.keyword, t.country_code,
                      t.search_id, t.config, t.status, t.attempt, t.max_attempts, t.due_at, t.lease_owner,
                      t.lease_token, t.lease_expires_at, t.cancel_requested_at, t.terminal_reason,
                      t.last_error, t.total_found, t.imported_count, t.duplicate_count,
                      t.failed_count, t.version, t.created_at, t.updated_at
            """)
    List<CrawlTask> claimBatch(@Param("leaseOwner") String leaseOwner,
                               @Param("leaseToken") String leaseToken,
                               @Param("now") OffsetDateTime now,
                               @Param("leaseUntil") OffsetDateTime leaseUntil,
                               @Param("batchSize") int batchSize);

    /** 续租：只延长自己那一次执行的租约；返回 0 说明租约已被别人接管，本执行应尽快收手。 */
    @Update("""
            UPDATE crawl_tasks
               SET lease_expires_at = #{leaseUntil},
                   updated_at = now()
             WHERE id = #{id}
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND status = 'RUNNING'
            """)
    int renewLease(@Param("id") long id,
                   @Param("leaseToken") String leaseToken,
                   @Param("leaseUntil") OffsetDateTime leaseUntil);

    /**
     * 成功完成。
     *
     * <p>{@code cancel_requested_at IS NULL} 是取消优先规则的落点：取消已落库时本语句影响 0 行，
     * 调用方据此丢弃结果并把任务落成 CANCELLED，而不是让「刚好跑完」的执行覆盖用户意图。
     * {@code attempt = #{attempt}} 则挡住旧执行者：租约过期被接管后，原执行者迟到的完成写不进去。
     */
    @Update("""
            UPDATE crawl_tasks
               SET status = #{status},
                   total_found = #{totalFound},
                   imported_count = #{importedCount},
                   duplicate_count = #{duplicateCount},
                   failed_count = #{failedCount},
                   terminal_reason = #{terminalReason},
                   last_error = NULL,
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL,
                   updated_at = #{now},
                   version = version + 1
             WHERE id = #{id}
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND attempt = #{attempt}
               AND status = 'RUNNING'
               AND cancel_requested_at IS NULL
            """)
    int complete(@Param("id") long id,
                 @Param("leaseToken") String leaseToken,
                 @Param("attempt") int attempt,
                 @Param("status") String status,
                 @Param("totalFound") int totalFound,
                 @Param("importedCount") int importedCount,
                 @Param("duplicateCount") int duplicateCount,
                 @Param("failedCount") int failedCount,
                 @Param("terminalReason") String terminalReason,
                 @Param("now") OffsetDateTime now);

    /**
     * 失败后要么退避重排、要么进死信，一条语句两种结局；已请求取消的直接落 CANCELLED。
     *
     * <p>{@code CASE WHEN attempt >= max_attempts} 放在 SQL 里而不是先读后写：读到的 attempt 可能
     * 已被下一次抢占推进，先读后写会写出「超过上限仍在 PENDING」的坏状态。
     */
    @Update("""
            UPDATE crawl_tasks
               SET status = CASE WHEN cancel_requested_at IS NOT NULL THEN 'CANCELLED'
                                 WHEN attempt >= max_attempts THEN 'DEAD_LETTER'
                                 ELSE 'PENDING' END,
                   terminal_reason = CASE WHEN cancel_requested_at IS NOT NULL THEN 'CANCELLED'
                                          WHEN attempt >= max_attempts THEN #{terminalReason}
                                          ELSE terminal_reason END,
                   due_at = CASE WHEN cancel_requested_at IS NULL AND attempt < max_attempts
                                 THEN #{nextAttemptAt} ELSE due_at END,
                   last_error = #{error},
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL,
                   updated_at = #{now},
                   version = version + 1
             WHERE id = #{id}
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND attempt = #{attempt}
               AND status = 'RUNNING'
            """)
    int failAndReschedule(@Param("id") long id,
                          @Param("leaseToken") String leaseToken,
                          @Param("attempt") int attempt,
                          @Param("error") String error,
                          @Param("terminalReason") String terminalReason,
                          @Param("nextAttemptAt") OffsetDateTime nextAttemptAt,
                          @Param("now") OffsetDateTime now);

    /**
     * 请求取消：只记录取消意图（{@code cancel_requested_at}），不在此刻改状态。
     *
     * <p>PENDING 与 RUNNING 统一走「标记 → 由作业循环收尾」：抢到任务后执行器照常产出结果，
     * 但 {@link #markCompleted} 的 {@code cancel_requested_at IS NULL} 栅栏会拦住这次写入，
     * 由调用方改走 {@link #markCancelled}。这样「取消优先」只有一条代码路径，Q-14 的竞态
     * （取消落库 vs 执行器完成）才有真实发生的机会；若 PENDING 在此直接落 CANCELLED，
     * 「刚好跑完」的写根本不会被创建，栅栏无从验证。
     *
     * <p>{@code cancel_requested_at IS NOT NULL} 让重复取消幂等返回 1；从未请求取消的
     * 终态任务（已完成/死信）仍被拦下，由 Service 映射为 {@code STATE_CONFLICT}。
     */
    @Update("""
            UPDATE crawl_tasks
               SET cancel_requested_at = COALESCE(cancel_requested_at, #{now}),
                   updated_at = #{now},
                   version = version + 1
             WHERE id = #{id}
               AND owner_id = #{ownerId}
               AND (status IN ('PENDING', 'RUNNING') OR cancel_requested_at IS NOT NULL)
            """)
    int requestCancel(@Param("id") long id,
                      @Param("ownerId") long ownerId,
                      @Param("now") OffsetDateTime now);

    /** 取消收尾：执行者发现取消标记（或租约已被接管）后，把自己那一次执行落成 CANCELLED；用户取消记 {@code CANCEL_REQUESTED}。 */
    @Update("""
            UPDATE crawl_tasks
               SET status = 'CANCELLED',
                   terminal_reason = CASE WHEN cancel_requested_at IS NOT NULL THEN 'CANCEL_REQUESTED' ELSE COALESCE(terminal_reason, 'CANCELLED') END,
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL,
                   updated_at = #{now},
                   version = version + 1
             WHERE id = #{id}
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND attempt = #{attempt}
               AND status = 'RUNNING'
            """)
    int markCancelled(@Param("id") long id,
                      @Param("leaseToken") String leaseToken,
                      @Param("attempt") int attempt,
                      @Param("now") OffsetDateTime now);

    /** 按主键取任务（API 详情、执行者重读状态用）。 */
    @Select("SELECT * FROM crawl_tasks WHERE id = #{id}")
    CrawlTask findById(@Param("id") long id);

    /** 某用户的任务列表，按创建时间倒序。 */
    @Select("""
            SELECT * FROM crawl_tasks
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            """)
    List<CrawlTask> findRecentByOwner(@Param("ownerId") long ownerId, @Param("limit") int limit);

    /**
     * 采集任务分页（J11，API-07.03）：可选 status / sourceType 过滤，按创建时间倒序。
     *
     * <p>与列表页配套的是 {@link #countPageByOwner} 与 {@code countByStatus}（stats 卡）：
     * 一次列表请求固定 3 条语句，不按行回查（数据中心与 Lead Generation 共享路由，
     * 大分页必须避免逐行查询）。
     */
    @Select("""
            <script>
            SELECT * FROM crawl_tasks
             WHERE owner_id = #{ownerId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="sourceType != null and sourceType != ''">AND source_type = #{sourceType}</if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<CrawlTask> findPageByOwner(@Param("ownerId") long ownerId,
                                    @Param("status") String status,
                                    @Param("sourceType") String sourceType,
                                    @Param("limit") int limit,
                                    @Param("offset") int offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM crawl_tasks
             WHERE owner_id = #{ownerId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="sourceType != null and sourceType != ''">AND source_type = #{sourceType}</if>
            </script>
            """)
    long countPageByOwner(@Param("ownerId") long ownerId,
                          @Param("status") String status,
                          @Param("sourceType") String sourceType);

    /**
     * 重试（API-07.03）：只有失败/死信/取消的终态任务可重排attempt 归零、due_at=now，
     * 清掉取消意图与终态原因；命令事件由 Service 另发（Inbox 业务键含 attempt，
     * 不会撞上首次执行的已确认事件）。
     */
    @Update("""
            UPDATE crawl_tasks
               SET status = 'PENDING',
                   attempt = 0,
                   due_at = #{now},
                   cancel_requested_at = NULL,
                   terminal_reason = NULL,
                   last_error = NULL,
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL,
                   updated_at = #{now},
                   version = version + 1
             WHERE id = #{id}
               AND owner_id = #{ownerId}
               AND status IN ('FAILED', 'DEAD_LETTER', 'CANCELLED')
            """)
    int retry(@Param("id") long id, @Param("ownerId") long ownerId, @Param("now") OffsetDateTime now);

    /** 某来源的任务数（数据源页 taskCount，一条分组查询，不逐来源回查）。 */
    @Select("""
            SELECT source_type AS source_type, COUNT(*) AS total
              FROM crawl_tasks
             WHERE owner_id = #{ownerId}
             GROUP BY source_type
            """)
    List<SourceCount> countBySourceForOwner(@Param("ownerId") long ownerId);

    /** 搜索父任务下的采集子任务（API-07.02 详情/结果页，一条查询）。 */
    @Select("""
            SELECT * FROM crawl_tasks
             WHERE owner_id = #{ownerId} AND search_id = #{searchId}
             ORDER BY id
            """)
    List<CrawlTask> findBySearch(@Param("ownerId") long ownerId, @Param("searchId") long searchId);

    /** 子任务回写搜索锚点（SearchService 建任务后调用；create 阶段不知道搜索 ID）。 */
    @Update("UPDATE crawl_tasks SET search_id = #{searchId} WHERE id = #{id}")
    int linkSearch(@Param("id") long id, @Param("searchId") long searchId);

    /** 来源聚合行。 */
    class SourceCount {

        private String sourceType;

        private Long total;

        public String getSourceType() {
            return sourceType;
        }

        public void setSourceType(String sourceType) {
            this.sourceType = sourceType;
        }

        public Long getTotal() {
            return total;
        }

        public void setTotal(Long total) {
            this.total = total;
        }
    }

    /** 各状态任务数，用于积压与健康指标。 */
    @Select("SELECT status, COUNT(*) AS total FROM crawl_tasks GROUP BY status")
    List<StatusCount> countByStatus();

    /** 某 Owner 的各状态任务数（API-07.03 统计卡，一条 GROUP BY 查询）。 */
    @Select("""
            SELECT status, COUNT(*) AS total
              FROM crawl_tasks
             WHERE owner_id = #{ownerId}
             GROUP BY status
            """)
    List<StatusCount> countByStatusForOwner(@Param("ownerId") long ownerId);

    /** 详情读取（API-07.03）：显式列，不走 SELECT *。 */
    @Select("""
            SELECT id, owner_id, task_name, source_type, keyword, country_code, search_id, config,
                   status, attempt, max_attempts, due_at, lease_owner, lease_token,
                   lease_expires_at, cancel_requested_at, terminal_reason, last_error,
                   total_found, imported_count, duplicate_count, failed_count, version,
                   created_at, updated_at
              FROM crawl_tasks
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    CrawlTask findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 最老的可执行任务已等待秒数；队列为空时返回 {@code null}。 */
    @Select("""
            SELECT EXTRACT(EPOCH FROM (#{now} - MIN(due_at)))
              FROM crawl_tasks
             WHERE status IN ('PENDING', 'RUNNING')
            """)
    Double oldestDueAgeSeconds(@Param("now") OffsetDateTime now);

    /**
     * 命令事件到达：把待执行任务立刻变为可抢占（due_at=now）。
     *
     * <p>只对「还没跑过一次」的 PENDING 生效（{@code last_error IS NULL}）：失败退避中的任务
     * 也是 PENDING，但它的 due_at 是退避节奏，不能被一条重投的命令事件抹掉。终态任务不受影响。
     */
    @Update("""
            UPDATE crawl_tasks
               SET due_at = #{now}, updated_at = #{now}
             WHERE id = #{id} AND status = 'PENDING' AND last_error IS NULL
            """)
    int makeDue(@Param("id") long id, @Param("now") OffsetDateTime now);

    /** 状态聚合行。 */
    class StatusCount {

        private String status;

        private Long total;

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public Long getTotal() {
            return total;
        }

        public void setTotal(Long total) {
            this.total = total;
        }
    }
}
