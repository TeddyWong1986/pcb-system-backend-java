package com.pcb.leadintelligence.followup.mapper;

import com.pcb.leadintelligence.followup.domain.FollowupTaskHistory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 跟进活动历史 Mapper（followup_task_history，J16）。
 *
 * <p>历史只追加，不修改；查询按动作时间倒序，detail 为人读摘要。
 */
@Mapper
public interface FollowupTaskHistoryMapper {

    @Insert("""
            INSERT INTO followup_task_history (id, owner_id, task_id, action, actor_id, actor_label,
                                               request_id, before_data, after_data, occurred_at)
            VALUES (#{id}, #{ownerId}, #{taskId}, #{action}, #{actorId}, #{actorLabel},
                    #{requestId}, CAST(#{beforeData} AS JSONB), CAST(#{afterData} AS JSONB), #{occurredAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("taskId") long taskId,
               @Param("action") String action,
               @Param("actorId") Long actorId,
               @Param("actorLabel") String actorLabel,
               @Param("requestId") String requestId,
               @Param("beforeData") String beforeData,
               @Param("afterData") String afterData,
               @Param("occurredAt") OffsetDateTime occurredAt);

    /** 单任务历史（详情页时间线）。 */
    @Select("""
            SELECT h.id AS id, h.task_id AS taskId, h.action AS action, h.actor_id AS actorId,
                   h.actor_label AS actorLabel, h.request_id AS requestId,
                   h.before_data AS beforeData, h.after_data AS afterData, h.occurred_at AS occurredAt,
                   t.company_id AS companyId, c.company_name AS companyName, ct.full_name AS contactName,
                   t.rule_id AS ruleId
              FROM followup_task_history h
              JOIN followup_tasks t ON t.id = h.task_id
              JOIN companies c ON c.id = t.company_id AND c.owner_id = h.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = h.owner_id
             WHERE h.owner_id = #{ownerId} AND h.task_id = #{taskId}
             ORDER BY h.occurred_at DESC, h.id DESC
             LIMIT #{size} OFFSET #{offset}
            """)
    List<HistoryRow> findByTask(@Param("ownerId") long ownerId,
                                @Param("taskId") long taskId,
                                @Param("offset") int offset,
                                @Param("size") int size);

    @Select("""
            SELECT COUNT(*) FROM followup_task_history h
             WHERE h.owner_id = #{ownerId} AND h.task_id = #{taskId}
            """)
    long countByTask(@Param("ownerId") long ownerId, @Param("taskId") long taskId);

    /**
     * 历史分页（Vue FollowupHistoryItem）。
     *
     * @param event 动作过滤（created/rescheduled/paused/resumed/completed/cancelled/auto_stopped）
     * @param keyword detail 或 actor_label 模糊
     * @param ruleId 规则过滤（JOIN 任务 rule_id）
     * @param from   occurred_at 下界（ISO），null=不限
     * @param to     occurred_at 上界（ISO），null=不限
     */
    @Select("""
            <script>
            SELECT h.id AS id, h.task_id AS taskId, h.action AS action, h.actor_id AS actorId,
                   h.actor_label AS actorLabel, h.request_id AS requestId,
                   h.before_data AS beforeData, h.after_data AS afterData, h.occurred_at AS occurredAt,
                   t.company_id AS companyId, c.company_name AS companyName, ct.full_name AS contactName,
                   t.rule_id AS ruleId
              FROM followup_task_history h
              JOIN followup_tasks t ON t.id = h.task_id AND t.owner_id = h.owner_id
              JOIN companies c ON c.id = t.company_id AND c.owner_id = h.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = h.owner_id
             WHERE h.owner_id = #{ownerId}
              <if test="event != null and event != ''"> AND h.action = #{event} </if>
              <if test="ruleId != null"> AND t.rule_id = #{ruleId} </if>
              <if test="keyword != null and keyword != ''">
                AND (h.after_data::text ILIKE CONCAT('%', #{keyword}, '%')
                     OR h.actor_label ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="from != null"> AND h.occurred_at &gt;= #{from} </if>
              <if test="to != null"> AND h.occurred_at &lt; #{to} </if>
             ORDER BY h.occurred_at DESC, h.id DESC
             LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<HistoryRow> findPage(@Param("ownerId") long ownerId,
                              @Param("event") String event,
                              @Param("ruleId") Long ruleId,
                              @Param("keyword") String keyword,
                              @Param("from") OffsetDateTime from,
                              @Param("to") OffsetDateTime to,
                              @Param("offset") int offset,
                              @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM followup_task_history h
             JOIN followup_tasks t ON t.id = h.task_id AND t.owner_id = h.owner_id
             WHERE h.owner_id = #{ownerId}
              <if test="event != null and event != ''"> AND h.action = #{event} </if>
              <if test="ruleId != null"> AND t.rule_id = #{ruleId} </if>
              <if test="keyword != null and keyword != ''">
                AND (h.after_data::text ILIKE CONCAT('%', #{keyword}, '%')
                     OR h.actor_label ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="from != null"> AND h.occurred_at &gt;= #{from} </if>
              <if test="to != null"> AND h.occurred_at &lt; #{to} </if>
            </script>
            """)
    long countPage(@Param("ownerId") long ownerId,
                   @Param("event") String event,
                   @Param("ruleId") Long ruleId,
                   @Param("keyword") String keyword,
                   @Param("from") OffsetDateTime from,
                   @Param("to") OffsetDateTime to);

    /** 历史行。 */
    record HistoryRow(Long id, Long taskId, String action, Long actorId, String actorLabel,
                      String requestId, Object beforeData, Object afterData,
                      OffsetDateTime occurredAt, Long companyId, String companyName,
                      String contactName, Long ruleId) {
    }

    /** 动作计数（/followups/history 的 counts 卡）。 */
    @Select("""
            SELECT action, COUNT(*) AS n
              FROM followup_task_history
             WHERE owner_id = #{ownerId}
             GROUP BY action
            """)
    List<ActionCount> countsByAction(@Param("ownerId") long ownerId);

    record ActionCount(String action, long n) {
    }
}
