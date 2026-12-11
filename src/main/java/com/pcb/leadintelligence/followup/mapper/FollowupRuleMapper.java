package com.pcb.leadintelligence.followup.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.followup.domain.FollowupRule;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 跟进规则 Mapper（followup_rules，迁移 V15，J16）。
 */
@Mapper
public interface FollowupRuleMapper extends BaseMapper<FollowupRule> {

    /** 规则列表（按步骤序），含模板名/启用态/版本与任务计数（一条 JOIN 聚合查询）。 */
    @Select("""
            SELECT r.id, r.owner_id, r.name, r.order_no, r.delay_days, r.kind, r.template_id,
                   r.enabled, r.version, r.created_at, r.updated_at,
                   tpl.template_name, tpl.enabled AS template_enabled, tpl.version AS template_version,
                   (SELECT COUNT(*) FROM followup_tasks t
                     WHERE t.owner_id = r.owner_id AND t.rule_id = r.id
                       AND t.state IN ('open', 'paused')) AS open_tasks,
                   (SELECT COUNT(*) FROM followup_tasks t
                     WHERE t.owner_id = r.owner_id AND t.rule_id = r.id
                       AND t.state = 'completed') AS completed_tasks
              FROM followup_rules r
              LEFT JOIN email_templates tpl
                     ON tpl.id = r.template_id AND tpl.owner_id = r.owner_id
             WHERE r.owner_id = #{ownerId}
             ORDER BY r.order_no, r.id
            """)
    List<RuleRow> findAll(@Param("ownerId") long ownerId);

    /** Owner 范围内的单行读取（归属校验后使用）。 */
    @Select("SELECT * FROM followup_rules WHERE id = #{id} AND owner_id = #{ownerId}")
    FollowupRule findById(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 版本保存（乐观锁）：返回受影响行数，0 = 版本冲突。 */
    @Update("""
            UPDATE followup_rules
               SET name = #{name}, delay_days = #{delayDays}, kind = #{kind},
                   template_id = #{templateId}, enabled = #{enabled}, version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("ownerId") long ownerId,
                          @Param("id") long id,
                          @Param("expectedVersion") int expectedVersion,
                          @Param("name") String name,
                          @Param("delayDays") int delayDays,
                          @Param("kind") String kind,
                          @Param("templateId") Long templateId,
                          @Param("enabled") boolean enabled);

    /** 删除：有未终结（open/paused）任务时拒绝（服务层先检查，这里兜底条件）。 */
    @Update("""
            DELETE FROM followup_rules
             WHERE id = #{id} AND owner_id = #{ownerId}
               AND NOT EXISTS (SELECT 1 FROM followup_tasks t
                                WHERE t.owner_id = #{ownerId} AND t.rule_id = #{id}
                                  AND t.state IN ('open', 'paused'))
            """)
    int deleteIfNoOpenTasks(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 规则禁用（删除降级：有未终结任务时保留规则并禁用，Vue deleteRule 期望 disabled=true）。 */
    @Update("""
            UPDATE followup_rules
               SET enabled = FALSE, version = version + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int disable(@Param("ownerId") long ownerId, @Param("id") long id);

    // ------------------------------------------------------------------ 规则历史（V16）

    /** 规则变更留痕（created/updated/disabled/deleted）。 */
    @Insert("""
            INSERT INTO followup_rule_history (id, owner_id, rule_id, event, detail, version,
                                               occurred_at)
            VALUES (#{id}, #{ownerId}, #{ruleId}, #{event}, #{detail}, #{version}, #{occurredAt})
            """)
    int insertHistory(@Param("id") long id,
                       @Param("ownerId") long ownerId,
                       @Param("ruleId") long ruleId,
                       @Param("event") String event,
                       @Param("detail") String detail,
                       @Param("version") int version,
                       @Param("occurredAt") OffsetDateTime occurredAt);

    /** 规则历史（最近 30 条，按时间倒序）。 */
    @Select("""
            SELECT h.rule_id, h.event, h.detail, h.version, h.occurred_at
              FROM followup_rule_history h
              JOIN followup_rules r ON r.id = h.rule_id AND r.owner_id = h.owner_id
             WHERE h.owner_id = #{ownerId}
             ORDER BY h.occurred_at DESC, h.id DESC
             LIMIT 30
            """)
    List<RuleHistoryRow> findHistory(@Param("ownerId") long ownerId);

    /** 规则行投影（含模板与任务计数）。 */
    record RuleRow(Long id, Long ownerId, String name, Integer orderNo, Integer delayDays,
                   String kind, Long templateId, Boolean enabled, Integer version,
                   java.time.OffsetDateTime createdAt, java.time.OffsetDateTime updatedAt,
                   String templateName, Boolean templateEnabled, Integer templateVersion,
                   long openTasks, long completedTasks) {
    }

    /** 规则历史行（V16）。 */
    record RuleHistoryRow(Long ruleId, String event, String detail, Integer version,
                          OffsetDateTime occurredAt) {
    }
}
