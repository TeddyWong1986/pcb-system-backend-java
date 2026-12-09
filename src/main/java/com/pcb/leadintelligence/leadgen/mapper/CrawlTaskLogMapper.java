package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 采集任务日志持久化（API-07.03 日志抽屉）。按任务一次性取回全部日志（一条查询），
 * 按尝试分组由 Service 组装 {@code CrawlLogsResponse.attempts}。
 */
@Mapper
public interface CrawlTaskLogMapper extends BaseMapper<CrawlTaskLog> {

    @Select("""
            SELECT id, task_id, attempt, logged_at, level, message
              FROM crawl_task_logs
             WHERE task_id = #{taskId}
             ORDER BY logged_at, id
            """)
    List<CrawlTaskLog> findByTaskId(@Param("taskId") long taskId);

    /** 写一条日志（重试等生命周期事件；attempt 至少 1，与日志抽屉分组口径一致）。 */
    @Insert("INSERT INTO crawl_task_logs (id, task_id, attempt, logged_at, level, message) "
            + "VALUES (#{id}, #{taskId}, #{attempt}, #{loggedAt}, #{level}, #{message})")
    int insert(@Param("id") long id,
               @Param("taskId") long taskId,
               @Param("attempt") int attempt,
               @Param("loggedAt") OffsetDateTime loggedAt,
               @Param("level") String level,
               @Param("message") String message);
}
