package com.pcb.leadintelligence.followup.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.followup.domain.FollowupTask;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * è·Ÿè¿›ä»»åŠ¡ Mapperï¼ˆfollowup_tasksï¼Œè¿ç§» V15ï¼ŒJ16ï¼‰ã€‚
 *
 * <p>ä»Šæ—¥/é€¾æœŸè¾¹ç•Œç”±æœåŠ¡å±‚æŒ‰ Owner æ—¶åŒºç®—å¥½ä¼ å…¥ï¼ˆAPI-CONTRACT Â§4.2ï¼‰ã€‚
 */
@Mapper
public interface FollowupTaskMapper extends BaseMapper<FollowupTask> {

    /**
     * åˆ†é¡µæŸ¥è¯¢ï¼ˆä»»åŠ¡ + å…¬å¸ + è”ç³»äººä¸€æ¡ JOINï¼‰ã€‚
     *
     * @param states    å­˜å‚¨æ€è¿‡æ»¤ï¼ˆopen/paused/completed/cancelled çš„å­é›†ï¼›null/ç©º=å…¨éƒ¨ï¼‰
     * @param dueFrom   ä»Šæ—¥é›¶ç‚¹ï¼ˆOwner æ—¶åŒºï¼‰ï¼Œnull=ä¸é™
     * @param dueTo     æ˜Žæ—¥é›¶ç‚¹ï¼ˆOwner æ—¶åŒºï¼‰ï¼Œnull=ä¸é™
     */
    @Select("""
            <script>
            SELECT t.id, t.owner_id, t.company_id, t.contact_id, t.kind, t.rule_id, t.state,
                   t.due_at, t.completed_at, t.outcome, t.note, t.stop_reason, t.stopped_at,
                   t.created_at,
                   c.company_name, c.lead_grade, c.country_code, c.state AS company_state,
                   ct.full_name, ct.email, ct.email_status
              FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId}
              <if test="states != null and states.size() > 0">
                AND t.state IN
                <foreach collection="states" item="s" open="(" separator="," close=")">#{s}</foreach>
              </if>
              <if test="kind != null"> AND t.kind = #{kind} </if>
              <if test="companyId != null"> AND t.company_id = #{companyId} </if>
              <if test="keyword != null and keyword != ''">
                 AND (c.company_name ILIKE CONCAT('%', #{keyword}, '%')
                      OR ct.full_name ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="grade != null and grade != ''"> AND c.lead_grade = #{grade} </if>
              <if test="country != null and country != ''"> AND c.country_code = #{country} </if>
              <if test="ruleId != null"> AND t.rule_id = #{ruleId} </if>
              <if test="dueFrom != null"> AND t.due_at >= #{dueFrom} </if>
              <if test="dueTo != null"> AND t.due_at &lt; #{dueTo} </if>
              <if test="overdueOnly != null and overdueOnly">
                 AND t.due_at &lt; #{dueFrom}
              </if>
              <if test="overdueFrom != null"> AND t.due_at >= #{overdueFrom} </if>
              <if test="overdueTo != null"> AND t.due_at &lt; #{overdueTo} </if>
             ORDER BY t.due_at, t.id
             LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<TaskRow> findPage(@Param("ownerId") long ownerId,
                           @Param("states") List<String> states,
                           @Param("kind") String kind,
                           @Param("companyId") Long companyId,
                           @Param("keyword") String keyword,
                           @Param("grade") String grade,
                           @Param("country") String country,
                           @Param("ruleId") Long ruleId,
                           @Param("dueFrom") OffsetDateTime dueFrom,
                           @Param("dueTo") OffsetDateTime dueTo,
                           @Param("overdueOnly") Boolean overdueOnly,
                           @Param("overdueFrom") OffsetDateTime overdueFrom,
                           @Param("overdueTo") OffsetDateTime overdueTo,
                           @Param("offset") int offset,
                           @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId}
              <if test="states != null and states.size() > 0">
                AND t.state IN
                <foreach collection="states" item="s" open="(" separator="," close=")">#{s}</foreach>
              </if>
              <if test="kind != null"> AND t.kind = #{kind} </if>
              <if test="companyId != null"> AND t.company_id = #{companyId} </if>
              <if test="keyword != null and keyword != ''">
                AND (c.company_name ILIKE CONCAT('%', #{keyword}, '%')
                     OR ct.full_name ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="grade != null and grade != ''"> AND c.lead_grade = #{grade} </if>
              <if test="country != null and country != ''"> AND c.country_code = #{country} </if>
              <if test="ruleId != null"> AND t.rule_id = #{ruleId} </if>
              <if test="dueFrom != null"> AND t.due_at >= #{dueFrom} </if>
              <if test="dueTo != null"> AND t.due_at &lt; #{dueTo} </if>
              <if test="overdueOnly != null and overdueOnly">
                 AND t.due_at &lt; #{dueFrom}
              </if>
              <if test="overdueFrom != null"> AND t.due_at >= #{overdueFrom} </if>
              <if test="overdueTo != null"> AND t.due_at &lt; #{overdueTo} </if>
            </script>
            """)
    long countPage(@Param("ownerId") long ownerId,
                   @Param("states") List<String> states,
                   @Param("kind") String kind,
                   @Param("companyId") Long companyId,
                   @Param("keyword") String keyword,
                   @Param("grade") String grade,
                   @Param("country") String country,
                   @Param("ruleId") Long ruleId,
                   @Param("dueFrom") OffsetDateTime dueFrom,
                   @Param("dueTo") OffsetDateTime dueTo,
                   @Param("overdueOnly") Boolean overdueOnly,
                   @Param("overdueFrom") OffsetDateTime overdueFrom,
                   @Param("overdueTo") OffsetDateTime overdueTo);

    /** ç»Ÿè®¡å¡ï¼ˆä¸€æ¡èšåˆæŸ¥è¯¢ï¼‰ï¼šdueToday/overdue/next7/completed7/completedToday/paused/openã€‚ */
    @Select("""
            SELECT COUNT(*) FILTER (WHERE t.state IN ('open', 'paused')
                                      AND t.due_at >= #{dueFrom} AND t.due_at < #{dueTo}) AS due_today,
                   COUNT(*) FILTER (WHERE t.state IN ('open', 'paused') AND t.due_at < #{dueFrom}) AS overdue,
                   COUNT(*) FILTER (WHERE t.state IN ('open', 'paused')
                                      AND t.due_at >= #{dueTo} AND t.due_at < #{next8}) AS next_7,
                   COUNT(*) FILTER (WHERE t.state = 'completed'
                                      AND t.completed_at >= #{completedFrom}
                                      AND t.completed_at < #{completedTo}) AS completed_7,
                   COUNT(*) FILTER (WHERE t.state = 'completed'
                                      AND t.completed_at >= #{completedFromToday}
                                      AND t.completed_at < #{dueTo}) AS completed_today,
                   COUNT(*) FILTER (WHERE t.state = 'paused') AS paused,
                   COUNT(*) FILTER (WHERE t.state IN ('open', 'paused')) AS open
              FROM followup_tasks t
             WHERE t.owner_id = #{ownerId}
            """)
    StatsRow stats(@Param("ownerId") long ownerId,
                   @Param("dueFrom") OffsetDateTime dueFrom,
                   @Param("dueTo") OffsetDateTime dueTo,
                   @Param("next8") OffsetDateTime next8,
                   @Param("completedFrom") OffsetDateTime completedFrom,
                   @Param("completedTo") OffsetDateTime completedTo,
                   @Param("completedFromToday") OffsetDateTime completedFromToday);

    /**
     * Dashboard 跟进统计（J17）：三个桶与 Mock 口径一致——
     * today=[from, to)、overdue=[0, from)、next7=[to, next7End)（不含今日）。
     */
    @Select("""
            SELECT COUNT(*) FILTER (WHERE state IN ('open', 'paused')
                                      AND due_at >= #{from} AND due_at < #{to}) AS today,
                   COUNT(*) FILTER (WHERE state IN ('open', 'paused')
                                      AND due_at < #{from}) AS overdue,
                   COUNT(*) FILTER (WHERE state IN ('open', 'paused')
                                      AND due_at >= #{to} AND due_at < #{next7End}) AS next7
              FROM followup_tasks
             WHERE owner_id = #{ownerId}
            """)
    DashboardBucket dashboardBuckets(@Param("ownerId") long ownerId,
                                     @Param("from") OffsetDateTime from,
                                     @Param("to") OffsetDateTime to,
                                     @Param("next7End") OffsetDateTime next7End);

    /**
     * J17 Dashboard 跟进行：open/paused 且 due_at &lt; next7End 的任务，附带桶标签
     * （today / overdue / next7），按到期升序。overdue 列表倒序由服务层处理。
     */
    @Select("""
            SELECT t.id, t.owner_id AS ownerId, t.company_id AS companyId,
                   t.contact_id AS contactId, t.kind, t.rule_id AS ruleId, t.state,
                   t.due_at AS dueAt, t.completed_at AS completedAt, t.outcome, t.note,
                   t.stop_reason AS stopReason, t.stopped_at AS stoppedAt,
                   t.created_at AS createdAt,
                   c.company_name AS companyName, c.lead_grade AS leadGrade,
                   c.country_code AS countryCode, c.state AS companyState,
                   ct.full_name AS contactName, ct.email AS email,
                   CASE WHEN t.due_at >= #{from} AND t.due_at < #{to} THEN 'today'
                        WHEN t.due_at < #{from} THEN 'overdue'
                        ELSE 'next7' END AS bucket
              FROM followup_tasks t
              LEFT JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId} AND t.state IN ('open', 'paused')
               AND t.due_at < #{next7End}
             ORDER BY t.due_at, t.id
            """)
    List<DashboardTaskRow> dashboardBucketRows(@Param("ownerId") long ownerId,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to,
                                               @Param("next7End") OffsetDateTime next7End);

    /** å•è¡Œè¯»å–ï¼ˆå½’å±žé™å®šï¼‰ã€‚ */
    @Select("""
            SELECT t.id, t.owner_id, t.company_id, t.contact_id, t.kind, t.rule_id, t.state,
                   t.due_at, t.completed_at, t.outcome, t.note, t.stop_reason, t.stopped_at,
                   t.created_at,
                   c.company_name, c.lead_grade, c.country_code, c.state AS company_state,
                   ct.full_name, ct.email, ct.email_status
              FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.id = #{id} AND t.owner_id = #{ownerId}
            """)
    TaskRow findRowById(@Param("ownerId") long ownerId, @Param("id") long id);

    /** æ—¥åŽ†èšåˆï¼šæŒ‰ Owner æ—¶åŒºæŠŠ due_at è½åˆ°çš„æ—¥æœŸåˆ†ç»„ï¼ˆä¸€ä¸ªæœˆä¸€æ¡æŸ¥è¯¢ï¼‰ã€‚ */
    @Select("""
            <script>
            SELECT (t.due_at AT TIME ZONE #{tz})::date AS d,
                   COUNT(*) FILTER (WHERE t.state IN ('open', 'paused')) AS open,
                   COUNT(*) FILTER (WHERE t.state IN ('open', 'paused')
                                      AND t.due_at &lt; (((t.due_at AT TIME ZONE #{tz})::date)::timestamp AT TIME ZONE #{tz})) AS overdue,
                   COUNT(*) FILTER (WHERE t.state = 'completed') AS completed,
                   COUNT(*) FILTER (WHERE t.state = 'paused') AS paused
              FROM followup_tasks t
             WHERE t.owner_id = #{ownerId}
              <if test="from != null"> AND t.due_at >= #{from} </if>
              <if test="to != null"> AND t.due_at &lt; #{to} </if>
             GROUP BY d
            </script>
            """)
    List<CalendarRow> calendarRows(@Param("ownerId") long ownerId,
                                   @Param("tz") String tz,
                                   @Param("from") OffsetDateTime from,
                                   @Param("to") OffsetDateTime to);

    /** å®Œæˆï¼ˆæ¡ä»¶æ›´æ–°ï¼šåªä»Ž open/paused å®Œæˆï¼›è¿”å›ž 0 = å·²ç»ˆç»“/ä¸å­˜åœ¨ â†’ å¹‚ç­‰æˆ– 409ï¼‰ã€‚ */
    @Update("""
            UPDATE followup_tasks
               SET state = 'completed', completed_at = #{completedAt}, outcome = #{outcome},
                   note = #{note}, version = version + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND state IN ('open', 'paused')
            """)
    int complete(@Param("ownerId") long ownerId,
                 @Param("id") long id,
                 @Param("outcome") String outcome,
                 @Param("note") String note,
                 @Param("completedAt") OffsetDateTime completedAt);

    /** å¹‚ç­‰å®Œæˆï¼ˆä»»æ„æ€è¿”å›žæ˜¯å¦å‘½ä¸­ï¼‰ã€‚ */
    @Select("""
            SELECT COUNT(*) FROM followup_tasks
             WHERE id = #{id} AND owner_id = #{ownerId} AND state = 'completed'
            """)
    long countCompleted(@Param("ownerId") long ownerId, @Param("id") long id);

    /** æ”¹æœŸï¼ˆä»… open/pausedï¼›è¿”å›ž 0 = çŠ¶æ€å†²çªï¼‰ã€‚ */
    @Update("""
            UPDATE followup_tasks
               SET due_at = #{dueAt}, version = version + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND state IN ('open', 'paused')
            """)
    int reschedule(@Param("ownerId") long ownerId,
                   @Param("id") long id,
                   @Param("dueAt") OffsetDateTime dueAt);

    /** æš‚åœï¼ˆä»… openï¼›reason è½ stop_reason ç•™ç—•ï¼‰ã€‚ */
    @Update("""
            UPDATE followup_tasks
               SET state = 'paused', stop_reason = #{reason}, version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND state = 'open'
            """)
    int pause(@Param("ownerId") long ownerId,
              @Param("id") long id,
              @Param("reason") String reason);

    /** æ¢å¤ï¼ˆä»… pausedï¼›å¯é€‰æŠŠé€¾æœŸä»»åŠ¡æŒªåˆ°ä»Šå¤© 10:00ï¼‰ã€‚ */
    @Update("""
            <script>
            UPDATE followup_tasks
               SET state = 'open', stop_reason = NULL,
                    due_at = COALESCE(#{moveToToday}, due_at),
                   version = version + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND state = 'paused'
            </script>
            """)
    int resume(@Param("ownerId") long ownerId,
               @Param("id") long id,
               @Param("moveToToday") OffsetDateTime moveToToday);

    /** å–æ¶ˆï¼ˆä»… openï¼›ç•™ç—• stop_reason/stopped_atï¼‰ã€‚ */
    @Update("""
            UPDATE followup_tasks
               SET state = 'cancelled', stop_reason = #{reason}, stopped_at = #{stoppedAt},
                   version = version + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND state = 'open'
            """)
    int cancel(@Param("ownerId") long ownerId,
               @Param("id") long id,
               @Param("reason") String reason,
               @Param("stoppedAt") OffsetDateTime stoppedAt);

    /** åœæ­¢çŸ©é˜µï¼ˆè‡ªåŠ¨åœæ­¢ï¼šopen/paused â†’ cancelledï¼Œç•™ç—•ï¼‰ã€‚ */
    @Update("""
            UPDATE followup_tasks
               SET state = 'cancelled', stop_reason = #{reason}, stopped_at = #{stoppedAt},
                   version = version + 1, updated_at = now()
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
               AND state IN ('open', 'paused')
            """)
    int autoStop(@Param("ownerId") long ownerId,
                 @Param("companyId") long companyId,
                 @Param("reason") String reason,
                 @Param("stoppedAt") OffsetDateTime stoppedAt);

    /** åœæ­¢çŸ©é˜µå‘½ä¸­çš„ä»»åŠ¡ï¼ˆåŽ†å²ç•™ç—•ç”¨ï¼‰ã€‚ */
    @Select("""
            SELECT t.id, t.owner_id, t.company_id, t.contact_id, t.kind, t.rule_id, t.state, t.due_at,
                   t.completed_at, t.outcome, t.note, t.stop_reason, t.stopped_at, t.created_at,
                   c.company_name, c.lead_grade, c.country_code, c.state AS company_state,
                   ct.full_name, ct.email, ct.email_status
              FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId} AND t.company_id = #{companyId}
               AND t.state IN ('open', 'paused')
             ORDER BY t.due_at, t.id
            """)
    List<TaskRow> findOpenByCompany(@Param("ownerId") long ownerId,
                                    @Param("companyId") long companyId);

    /** è”ç³»äººç»´åº¦åœç”¨ï¼ˆæŠ‘åˆ¶å‘½ä¸­ï¼šä»»åŠ¡è”ç³»äººé‚®ç®±è¢«æŠ‘åˆ¶ï¼‰ã€‚ */
    @Select("""
            SELECT t.id, t.owner_id, t.company_id, t.contact_id, t.kind, t.rule_id, t.state, t.due_at,
                   t.completed_at, t.outcome, t.note, t.stop_reason, t.stopped_at, t.created_at,
                   c.company_name, c.lead_grade, c.country_code, c.state AS company_state,
                   ct.full_name, ct.email, ct.email_status
              FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId} AND t.contact_id = #{contactId}
               AND t.state IN ('open', 'paused')
             ORDER BY t.due_at, t.id
            """)
    List<TaskRow> findOpenByContact(@Param("ownerId") long ownerId,
                                     @Param("contactId") long contactId);

    /** æŸè§„åˆ™ä¸‹æœªç»ˆç»“ä»»åŠ¡ï¼ˆè‡ªåŠ¨ç”Ÿæˆå¹‚ç­‰ï¼šå·²æœ‰ open/paused åˆ™å¤ç”¨ï¼Œä¸å†æ’å…¥ï¼‰ã€‚ */
    @Select("""
            SELECT t.id, t.owner_id, t.company_id, t.contact_id, t.kind, t.rule_id, t.state,
                   t.due_at, t.completed_at, t.outcome, t.note, t.stop_reason, t.stopped_at,
                   t.created_at,
                   c.company_name, c.lead_grade, c.country_code, c.state AS company_state,
                   ct.full_name, ct.email, ct.email_status
              FROM followup_tasks t
              JOIN companies c ON c.id = t.company_id AND c.owner_id = t.owner_id
              LEFT JOIN contacts ct ON ct.id = t.contact_id AND ct.owner_id = t.owner_id
             WHERE t.owner_id = #{ownerId} AND t.rule_id = #{ruleId} AND t.company_id = #{companyId}
               AND t.state IN ('open', 'paused')
             ORDER BY t.due_at, t.id
             LIMIT 1
            """)
    List<TaskRow> findOpenByRule(@Param("ownerId") long ownerId,
                                 @Param("ruleId") long ruleId,
                                 @Param("companyId") long companyId);
    /** æ–°å»ºåŽå®šä½æ–°è¡Œï¼ˆinsertTask ä¸å›žå¡«è‡ªå¢ž/é›ªèŠ± idï¼‰ã€‚ */
    @Select("""
            SELECT MAX(t.id) FROM followup_tasks t
             WHERE t.owner_id = #{ownerId} AND t.company_id = #{companyId}
            """)
    Long selectMaxIdByCompany(@Param("ownerId") long ownerId,
                              @Param("companyId") long companyId);

    /** æŸè§„åˆ™ä¸‹æœªç»ˆç»“ä»»åŠ¡æ•°ï¼ˆåˆ é™¤è§„åˆ™å‰æ£€æŸ¥ / è‡ªåŠ¨ç”Ÿæˆå¹‚ç­‰ï¼‰ã€‚ */
    @Select("""
            SELECT COUNT(*) FROM followup_tasks t
             WHERE t.owner_id = #{ownerId} AND t.rule_id = #{ruleId}
               AND t.state IN ('open', 'paused')
            """)
    long countOpenByRule(@Param("ownerId") long ownerId, @Param("ruleId") long ruleId);

    /** æŸå…¬å¸å…¨éƒ¨æœªç»ˆç»“ä»»åŠ¡ï¼ˆè‡ªåŠ¨ç”Ÿæˆå¹‚ç­‰ï¼šå·²æœ‰ open/paused åˆ™ä¸é‡å¤å»ºï¼‰ã€‚ */
    @Select("""
            SELECT COUNT(*) FROM followup_tasks t
             WHERE t.owner_id = #{ownerId} AND t.company_id = #{companyId}
               AND t.state IN ('open', 'paused')
            """)
    long countOpenByCompany(@Param("ownerId") long ownerId, @Param("companyId") long companyId);

    /** æ‰¹é‡æ’å…¥ï¼ˆè‡ªåŠ¨ç”Ÿæˆï¼›éƒ¨åˆ†å”¯ä¸€ç´¢å¼•å…œåº•å¹¶å‘é‡å¤ï¼‰ã€‚ */
    @Insert("""
            INSERT INTO followup_tasks (id, owner_id, company_id, contact_id, kind, rule_id,
                                         state, due_at, version)
            VALUES (#{id}, #{ownerId}, #{companyId}, #{contactId}, #{kind}, #{ruleId},
                    'open', #{dueAt}, 0)
            """)
    int insertTask(@Param("id") long id,
                   @Param("ownerId") long ownerId,
                   @Param("companyId") long companyId,
                   @Param("contactId") Long contactId,
                   @Param("kind") String kind,
                   @Param("ruleId") Long ruleId,
                   @Param("dueAt") OffsetDateTime dueAt);

    /** å…³è”å‘ä¿¡ï¼ˆå®Œæˆ EMAIL_SENT çš„è¯æ®ï¼›ä»»åŠ¡ â†’ æœ€è¿‘ä¸€æ¡å‘ä¿¡ä½œä¸šï¼‰ã€‚ */
    @Select("""
            SELECT j.id, j.subject, j.created_at, j.status
              FROM email_send_jobs j
             WHERE j.owner_id = #{ownerId} AND j.followup_task_id = #{taskId}
             ORDER BY j.created_at DESC, j.id DESC
             LIMIT 1
            """)
    SendJobRow findLatestSendJob(@Param("ownerId") long ownerId,
                                 @Param("taskId") long taskId);

    /** é”šç‚¹ï¼šå…¬å¸é¦–å°å·²æŽ¥å—ï¼ˆACCEPTEDï¼‰å‡ºç«™å‘ä¿¡æ—¶é—´ï¼ˆè®¡åˆ’ Day0 åŸºå‡†ï¼›æ— åˆ™ nullï¼‰ã€‚ */
    @Select("""
            SELECT MIN(j.created_at)
              FROM email_send_jobs j
             WHERE j.owner_id = #{ownerId} AND j.company_id = #{companyId}
               AND j.status = 'ACCEPTED'
            """)
    OffsetDateTime anchorOf(@Param("ownerId") long ownerId, @Param("companyId") long companyId);

    /** ä»»åŠ¡è¡ŒæŠ•å½±ã€‚ */
    record TaskRow(Long id, Long ownerId, Long companyId, Long contactId, String kind,
                   Long ruleId, String state, OffsetDateTime dueAt, OffsetDateTime completedAt,
                   String outcome, String note, String stopReason, OffsetDateTime stoppedAt,
                   OffsetDateTime createdAt, String companyName, String leadGrade,
                   String countryCode, String companyState, String contactName, String email,
                   String emailStatus) {
    }

    /** Dashboard é‡è·Ÿè¡Œï¼ˆJ17ï¼‰ï¼šä¸Ž dashboardBucketRows æŽ§å‡ºåˆ—ä¸€ä¸€å°Œå…¨ï¼Œå¢€å…¥ bucket åˆ—ã€‚ */
    record DashboardTaskRow(Long id, Long ownerId, Long companyId, Long contactId, String kind,
                           Long ruleId, String state, OffsetDateTime dueAt, OffsetDateTime completedAt,
                           String outcome, String note, String stopReason, OffsetDateTime stoppedAt,
                           OffsetDateTime createdAt, String companyName, String leadGrade,
                           String countryCode, String companyState, String contactName, String email,
                           String bucket) {
    }

    /** ç»Ÿè®¡è¡Œã€‚ */
    record StatsRow(long dueToday, long overdue, long next7, long completed7,
                    long completedToday, long paused, long open) {
    }

    /** Dashboard follow-up buckets (J17). */
    record DashboardBucket(long today, long overdue, long next7) {
    }

    /** æ—¥åŽ†è¡Œã€‚ */
    record CalendarRow(java.time.LocalDate date, long open, long overdue, long completed,
                        long paused) {
    }

    /** å…³è”å‘ä¿¡è¡Œã€‚ */
    record SendJobRow(Long id, String subject, OffsetDateTime createdAt, String status) {
    }
}
