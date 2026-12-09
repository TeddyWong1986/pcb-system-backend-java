package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskResult;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * {@code crawl_task_results} Mapper：只负责 SQL，不承载业务规则。
 *
 * <p>写入用 {@code ON CONFLICT DO NOTHING}：唯一键 {@code (task_id, attempt)} 就是幂等约束，
 * 重复投递与乱序（旧 attempt 迟到）都撞它，返回 0 表示「这条回执已经落过」，调用方据此
 * 确认 offset 而不重跑业务。
 */
@Mapper
public interface CrawlTaskResultMapper extends BaseMapper<CrawlTaskResult> {

    /**
     * 落一条结果回执：冲突即视为重复投递，不覆盖已存在的回执。
     *
     * @return 1=首次落库；0=同一 (task_id, attempt) 已存在（重复或乱序迟到）
     */
    @Insert("""
            INSERT INTO crawl_task_results
                (id, task_id, owner_id, attempt, status, total_found, imported_count,
                 duplicate_count, failed_count, terminal_reason, event_id, recorded_at)
            VALUES
                (#{id}, #{taskId}, #{ownerId}, #{attempt}, #{status}, #{totalFound}, #{importedCount},
                 #{duplicateCount}, #{failedCount}, #{terminalReason}, CAST(#{eventId} AS uuid), #{recordedAt})
            ON CONFLICT (task_id, attempt) DO NOTHING
            """)
    int insertIgnore(@Param("id") long id,
                      @Param("taskId") long taskId,
                      @Param("ownerId") long ownerId,
                      @Param("attempt") int attempt,
                      @Param("status") String status,
                      @Param("totalFound") int totalFound,
                      @Param("importedCount") int importedCount,
                      @Param("duplicateCount") int duplicateCount,
                      @Param("failedCount") int failedCount,
                      @Param("terminalReason") String terminalReason,
                      @Param("eventId") String eventId,
                      @Param("recordedAt") java.time.OffsetDateTime recordedAt);

    /** 某作业的全部回执（按尝试时间正序），审计与重放核对用。 */
    @Select("""
            SELECT * FROM crawl_task_results
             WHERE task_id = #{taskId}
             ORDER BY attempt, recorded_at
            """)
    List<CrawlTaskResult> findByTaskId(@Param("taskId") long taskId);

    /** 最近一次回执（API-07.03 读取时推导 target/total；无回执返回 null）。 */
    @Select("""
            SELECT * FROM crawl_task_results
             WHERE task_id = #{taskId}
             ORDER BY attempt DESC, recorded_at DESC
             LIMIT 1
            """)
    CrawlTaskResult findLatestByTaskId(@Param("taskId") long taskId);
}
