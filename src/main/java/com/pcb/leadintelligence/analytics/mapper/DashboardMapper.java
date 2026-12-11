package com.pcb.leadintelligence.analytics.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Dashboard 聚合查询（J08）。
 *
 * <p>每个端点固定条数 SQL：overview 2 条、其余各 1 条、activities 1 条；空壳端点（followup、
 * pending-replies、notifications）不查库。全部带 {@code owner_id} 过滤，归档公司用
 * {@code archived_at IS NULL} 过滤，与 CRM 列表口径一致。
 */
@Mapper
public interface DashboardMapper {

    /** D1 公司侧计数：总数、窗口内新增、上期新增、qualifiedLeads 口径（阶段 ≥ QUALIFIED）。 */
    @Select("""
            SELECT
              COUNT(*) FILTER (WHERE archived_at IS NULL) AS total_companies,
              COUNT(*) FILTER (WHERE archived_at IS NULL
                                 AND created_at >= #{from} AND created_at < #{to}) AS new_leads,
              COUNT(*) FILTER (WHERE archived_at IS NULL
                                 AND created_at >= #{prevFrom} AND created_at < #{from}) AS new_leads_prev,
              COUNT(*) FILTER (WHERE archived_at IS NULL
                                 AND lead_status IN ('QUALIFIED', 'INTERESTED', 'QUOTATION',
                                                     'SAMPLE', 'NEGOTIATION', 'WON')) AS qualified_leads
            FROM companies
            WHERE owner_id = #{ownerId}
            """)
    Map<String, Object> overviewCompanyCounts(@Param("ownerId") Long ownerId,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to,
                                               @Param("prevFrom") OffsetDateTime prevFrom);

    /** D1 联系人侧计数：总数、窗口内新增、上期新增（冻结口径：取联系人表，不用公司 contacts 字段）。 */
    @Select("""
            SELECT
              COUNT(*) FILTER (WHERE archived_at IS NULL) AS total_contacts,
              COUNT(*) FILTER (WHERE archived_at IS NULL
                                 AND created_at >= #{from} AND created_at < #{to}) AS contacts_new,
              COUNT(*) FILTER (WHERE archived_at IS NULL
                                 AND created_at >= #{prevFrom} AND created_at < #{from}) AS contacts_prev
            FROM contacts
            WHERE owner_id = #{ownerId}
            """)
    Map<String, Object> overviewContactCounts(@Param("ownerId") Long ownerId,
                                              @Param("from") OffsetDateTime from,
                                              @Param("to") OffsetDateTime to,
                                              @Param("prevFrom") OffsetDateTime prevFrom);

    /** D2 每日新增：{@code date} 为 Owner 时区（#{zone}）下的 {@code YYYY-MM-DD}。 */
    @Select("""
            SELECT to_char(created_at AT TIME ZONE #{zone}, 'YYYY-MM-DD') AS d, COUNT(*) AS c
            FROM companies
            WHERE owner_id = #{ownerId} AND archived_at IS NULL
              AND created_at >= #{from} AND created_at < #{to}
            GROUP BY 1
            """)
    List<Map<String, Object>> leadsTrendByDay(@Param("ownerId") Long ownerId,
                                               @Param("zone") String zone,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to);

    /** D3 国家分布，按数量降序。 */
    @Select("""
            SELECT country_code AS country_code,
                   COALESCE(country_name, country_code) AS country_name,
                   COUNT(*) AS count
            FROM companies
            WHERE owner_id = #{ownerId} AND archived_at IS NULL
            GROUP BY country_code, country_name
            ORDER BY count DESC, country_code
            """)
    List<Map<String, Object>> countryStats(@Param("ownerId") Long ownerId);

    /** D4 等级分布（lead_grade 为空即未评级）。 */
    @Select("""
            SELECT lead_grade AS grade, COUNT(*) AS count
            FROM companies
            WHERE owner_id = #{ownerId} AND archived_at IS NULL
            GROUP BY lead_grade
            """)
    List<Map<String, Object>> gradeStats(@Param("ownerId") Long ownerId);

    /** D5 来源分布（source 为空计入 OTHER）。 */
    @Select("""
            SELECT source AS source, COUNT(*) AS count
            FROM companies
            WHERE owner_id = #{ownerId} AND archived_at IS NULL
            GROUP BY source
            """)
    List<Map<String, Object>> sourceStats(@Param("ownerId") Long ownerId);

    /** D6 状态分布，供漏斗累计与 excluded 计数。 */
    @Select("""
            SELECT lead_status AS status, COUNT(*) AS count
            FROM companies
            WHERE owner_id = #{ownerId} AND archived_at IS NULL
            GROUP BY lead_status
            """)
    List<Map<String, Object>> statusCounts(@Param("ownerId") Long ownerId);

    /** D9 活动流：最近 8 条公司审计事件，join 公司名；occurred_at 直接取 epoch 毫秒。 */
    @Select("""
            SELECT e.entity_id AS entity_id, e.action AS action,
                   CAST(EXTRACT(EPOCH FROM e.occurred_at) * 1000 AS BIGINT) AS occurred_at,
                   c.company_name AS company_name, c.source AS source
            FROM audit_events e
            JOIN companies c ON c.id = e.entity_id
            WHERE e.owner_id = #{ownerId} AND e.entity_type = 'company'
            ORDER BY e.occurred_at DESC, e.id DESC
            LIMIT 8
            """)
    List<Map<String, Object>> recentCompanyEvents(@Param("ownerId") Long ownerId);

    /**
     * J17 邮件侧计数（冻结口径）：{@code sent} = 已尝试投递（ACCEPTED/FAILED/UNKNOWN），
     * {@code accepted} = ACCEPTED，{@code failed} = FAILED，{@code unknown} = UNKNOWN。
     * QUEUED/SENDING/BLOCKED/PAUSED/CANCELLED 不是尝试，不计入（EMAIL-FLOW §5 三分法）。
     */
    @Select("""
            SELECT
              COUNT(*) FILTER (WHERE status IN ('ACCEPTED','FAILED','UNKNOWN')
                                 AND created_at >= #{from} AND created_at < #{to}) AS sent,
              COUNT(*) FILTER (WHERE status IN ('ACCEPTED','FAILED','UNKNOWN')
                                 AND created_at >= #{prevFrom} AND created_at < #{from}) AS sent_prev,
              COUNT(*) FILTER (WHERE status = 'ACCEPTED'
                                 AND created_at >= #{from} AND created_at < #{to}) AS accepted,
              COUNT(*) FILTER (WHERE status = 'FAILED'
                                 AND created_at >= #{from} AND created_at < #{to}) AS failed,
              COUNT(*) FILTER (WHERE status = 'UNKNOWN'
                                 AND created_at >= #{from} AND created_at < #{to}) AS unknown
            FROM email_send_jobs
            WHERE owner_id = #{ownerId}
            """)
    Map<String, Object> emailOverviewCounts(@Param("ownerId") Long ownerId,
                                             @Param("from") OffsetDateTime from,
                                             @Param("to") OffsetDateTime to,
                                             @Param("prevFrom") OffsetDateTime prevFrom);

    /**
     * J17 入站回复计数：{@code replied} = 窗口内收到，{@code unhandled} = 当前未处理快照
     * （不限时间，与预检「未处理回复」口径一致）。
     */
    @Select("""
            SELECT
              COUNT(*) FILTER (WHERE received_at >= #{from} AND received_at < #{to}) AS replied,
              COUNT(*) FILTER (WHERE received_at >= #{prevFrom} AND received_at < #{from}) AS replied_prev,
              COUNT(*) FILTER (WHERE status = 'UNHANDLED') AS unhandled
            FROM email_inbox_messages
            WHERE owner_id = #{ownerId}
            """)
    Map<String, Object> inboxOverviewCounts(@Param("ownerId") Long ownerId,
                                              @Param("from") OffsetDateTime from,
                                              @Param("to") OffsetDateTime to,
                                              @Param("prevFrom") OffsetDateTime prevFrom);

    /** J17 活动流：最近 8 条已尝试投递的出站邮件（join 公司名，occurred_at 为 epoch 毫秒）。 */
    @Select("""
            SELECT j.id, j.subject, j.status, COALESCE(c.company_name, 'Unknown company') AS company_name,
                   CAST(EXTRACT(EPOCH FROM j.created_at) * 1000 AS BIGINT) AS occurred_at
              FROM email_send_jobs j
              LEFT JOIN companies c ON c.id = j.company_id AND c.owner_id = j.owner_id
             WHERE j.owner_id = #{ownerId} AND j.status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
             ORDER BY j.created_at DESC, j.id DESC
             LIMIT 8
            """)
    List<Map<String, Object>> recentEmailEvents(@Param("ownerId") Long ownerId);

    /** J17 活动流：最近 8 条入站回复（occurred_at 为 epoch 毫秒）。 */
    @Select("""
            SELECT m.id, m.subject, m.from_email,
                   CAST(EXTRACT(EPOCH FROM m.received_at) * 1000 AS BIGINT) AS occurred_at
              FROM email_inbox_messages m
             WHERE m.owner_id = #{ownerId}
             ORDER BY m.received_at DESC, m.id DESC
             LIMIT 8
            """)
    List<Map<String, Object>> recentInboxEvents(@Param("ownerId") Long ownerId);
}
