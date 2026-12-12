package com.pcb.leadintelligence.analytics.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Analytics 扩展报表的聚合查询（J23，API-14.04）。
 *
 * <p>固定条数 SQL，与源表行数无关（Q-31）：
 * <ul>
 *   <li>来源表现：cohort 聚合 1 条 + 来源能力 1 条（能力由 {@code SourceService} 推导）；</li>
 *   <li>邮件表现：作业合计 1 + 抑制 1 + 回复归属 1 + 每日作业 1 + 每日回复 1 +
 *       模板 1 + 账号 1 + 账号作业 1；</li>
 *   <li>转化漏斗：漏斗 1 + 等级 1。</li>
 * </ul>
 * 公司口径统一为「未归档 + created_at 落在 [from, to)」；窗口参数为 null 表示不限（{@code days=all}）。
 * 公司级「是否联系过 / 是否回复过」一律用 EXISTS / 分组聚合判断，重复事件不会把计数放大。
 */
@Mapper
public interface AnalyticsMapper {

    /** 来源表现：每个来源一行，公司计数一次（主来源归因），重复发信/重复入站不放大计数。 */
    @Select("""
            WITH cohort AS (
                SELECT c.id, COALESCE(c.source, 'OTHER') AS source, c.lead_status
                  FROM companies c
                 WHERE c.owner_id = #{ownerId}
                   AND c.archived_at IS NULL
                   AND (CAST(#{from} AS timestamptz) IS NULL OR c.created_at >= CAST(#{from} AS timestamptz))
                   AND (CAST(#{to} AS timestamptz) IS NULL OR c.created_at < CAST(#{to} AS timestamptz))
                   AND (CAST(#{country} AS varchar) IS NULL OR c.country_code = CAST(#{country} AS varchar))
                   AND (CAST(#{source} AS varchar) IS NULL OR c.source = CAST(#{source} AS varchar))
                   AND (CAST(#{grade} AS varchar) IS NULL
                        OR (CAST(#{grade} AS varchar) = 'UNKNOWN' AND c.lead_grade IS NULL)
                        OR c.lead_grade = CAST(#{grade} AS varchar))
            ), opp AS (
                SELECT o.company_id, COUNT(*) AS cnt, BOOL_OR(o.stage = 'WON') AS won
                  FROM opportunities o
                  JOIN cohort ch ON ch.id = o.company_id
                 WHERE o.owner_id = #{ownerId}
                 GROUP BY o.company_id
            ), mail AS (
                SELECT j.company_id, BOOL_OR(j.status = 'ACCEPTED') AS contacted
                  FROM email_send_jobs j
                  JOIN cohort ch ON ch.id = j.company_id
                 WHERE j.owner_id = #{ownerId}
                 GROUP BY j.company_id
            ), reply AS (
                SELECT m.company_id, TRUE AS replied
                  FROM email_inbox_messages m
                  JOIN cohort ch ON ch.id = m.company_id
                 WHERE m.owner_id = #{ownerId} AND m.direction = 'INBOUND'
                 GROUP BY m.company_id
            )
            SELECT ch.source AS source,
                   COUNT(*) AS leads,
                   COUNT(*) FILTER (WHERE ch.lead_status IN
                       ('QUALIFIED', 'INTERESTED', 'QUOTATION', 'SAMPLE', 'NEGOTIATION', 'WON')) AS qualified,
                   COUNT(*) FILTER (WHERE mail.contacted) AS contacted,
                   COUNT(*) FILTER (WHERE reply.replied) AS replied,
                   COALESCE(SUM(opp.cnt), 0) AS opportunities,
                   COUNT(*) FILTER (WHERE ch.lead_status = 'WON' OR COALESCE(opp.won, FALSE)) AS won
              FROM cohort ch
              LEFT JOIN opp ON opp.company_id = ch.id
              LEFT JOIN mail ON mail.company_id = ch.id
              LEFT JOIN reply ON reply.company_id = ch.id
             GROUP BY ch.source
            """)
    List<Map<String, Object>> sourceCohortCounts(@Param("ownerId") long ownerId,
                                                 @Param("from") OffsetDateTime from,
                                                 @Param("to") OffsetDateTime to,
                                                 @Param("country") String country,
                                                 @Param("source") String source,
                                                 @Param("grade") String grade);

    /** 邮件合计：sent = 已尝试投递（ACCEPTED/FAILED/UNKNOWN），三分法见 J17 冻结口径。 */
    @Select("""
            SELECT COUNT(*) FILTER (WHERE status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')) AS sent,
                   COUNT(*) FILTER (WHERE status = 'ACCEPTED') AS accepted,
                   COUNT(*) FILTER (WHERE status = 'FAILED') AS failed,
                   COUNT(*) FILTER (WHERE status = 'UNKNOWN') AS unknown
              FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
               AND (CAST(#{from} AS timestamptz) IS NULL OR created_at >= CAST(#{from} AS timestamptz))
               AND (CAST(#{to} AS timestamptz) IS NULL OR created_at < CAST(#{to} AS timestamptz))
               AND (CAST(#{accountId} AS bigint) IS NULL OR account_id = CAST(#{accountId} AS bigint))
            """)
    Map<String, Object> emailTotals(@Param("ownerId") long ownerId,
                                    @Param("from") OffsetDateTime from,
                                    @Param("to") OffsetDateTime to,
                                    @Param("accountId") Long accountId);

    /** 抑制口径：只用未删除的抑制行；退订与确定退信分别计数。 */
    @Select("""
            SELECT COUNT(*) FILTER (WHERE reason = 'UNSUBSCRIBED') AS unsubscribed,
                   COUNT(*) FILTER (WHERE reason = 'BOUNCED') AS bounced
              FROM email_suppressions
             WHERE owner_id = #{ownerId}
               AND removed_at IS NULL
               AND (CAST(#{from} AS timestamptz) IS NULL OR created_at >= CAST(#{from} AS timestamptz))
               AND (CAST(#{to} AS timestamptz) IS NULL OR created_at < CAST(#{to} AS timestamptz))
            """)
    Map<String, Object> suppressionCounts(@Param("ownerId") long ownerId,
                                          @Param("from") OffsetDateTime from,
                                          @Param("to") OffsetDateTime to);

    /**
     * 回复归属：每条入站消息归属到「该公司最近一封已受理（ACCEPTED）发信」的账号。
     *
     * <p>入站表没有账号列（IMAP 按账号同步由 J14 交付），因此用可解释的确定性规则归属：
     * 同一时刻多条受理取 id 最大的一条；没有可归属账号时 account_id 为 null（计入 total 回复，
     * 不计入任何账号行），保证「账号行回复之和 ≤ 总回复」且不重复计数。
     */
    @Select("""
            WITH att AS (
                SELECT m.id,
                       (SELECT j.account_id
                          FROM email_send_jobs j
                         WHERE j.owner_id = m.owner_id
                           AND j.company_id = m.company_id
                           AND j.status = 'ACCEPTED'
                           AND COALESCE(j.sent_at, j.created_at) <= m.received_at
                         ORDER BY COALESCE(j.sent_at, j.created_at) DESC, j.id DESC
                         LIMIT 1) AS account_id
                  FROM email_inbox_messages m
                 WHERE m.owner_id = #{ownerId}
                   AND m.direction = 'INBOUND'
                   AND (CAST(#{from} AS timestamptz) IS NULL OR m.received_at >= CAST(#{from} AS timestamptz))
                   AND (CAST(#{to} AS timestamptz) IS NULL OR m.received_at < CAST(#{to} AS timestamptz))
            )
            SELECT account_id AS account_id, COUNT(*) AS replies
              FROM att
             GROUP BY account_id
            """)
    List<Map<String, Object>> replyAttribution(@Param("ownerId") long ownerId,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to);

    /** 邮件趋势：按 Owner 时区日边界分桶（Java 侧再合并成 day/week/month）。 */
    @Select("""
            SELECT to_char(created_at AT TIME ZONE #{zone}, 'YYYY-MM-DD') AS d,
                   COUNT(*) FILTER (WHERE status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')) AS sent,
                   COUNT(*) FILTER (WHERE status = 'ACCEPTED') AS accepted
              FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
               AND (CAST(#{from} AS timestamptz) IS NULL OR created_at >= CAST(#{from} AS timestamptz))
               AND (CAST(#{to} AS timestamptz) IS NULL OR created_at < CAST(#{to} AS timestamptz))
               AND (CAST(#{accountId} AS bigint) IS NULL OR account_id = CAST(#{accountId} AS bigint))
             GROUP BY 1
            """)
    List<Map<String, Object>> dailySent(@Param("ownerId") long ownerId,
                                        @Param("from") OffsetDateTime from,
                                        @Param("to") OffsetDateTime to,
                                        @Param("accountId") Long accountId,
                                        @Param("zone") String zone);

    /** 邮件趋势的回复曲线：入站按窗口逐日计数（账号筛选按归属结果过滤）。 */
    @Select("""
            WITH att AS (
                SELECT m.id, m.received_at,
                       (SELECT j.account_id
                          FROM email_send_jobs j
                         WHERE j.owner_id = m.owner_id
                           AND j.company_id = m.company_id
                           AND j.status = 'ACCEPTED'
                           AND COALESCE(j.sent_at, j.created_at) <= m.received_at
                         ORDER BY COALESCE(j.sent_at, j.created_at) DESC, j.id DESC
                         LIMIT 1) AS account_id
                  FROM email_inbox_messages m
                 WHERE m.owner_id = #{ownerId}
                   AND m.direction = 'INBOUND'
                   AND (CAST(#{from} AS timestamptz) IS NULL OR m.received_at >= CAST(#{from} AS timestamptz))
                   AND (CAST(#{to} AS timestamptz) IS NULL OR m.received_at < CAST(#{to} AS timestamptz))
            )
            SELECT to_char(received_at AT TIME ZONE #{zone}, 'YYYY-MM-DD') AS d, COUNT(*) AS replies
              FROM att
             WHERE (CAST(#{accountId} AS bigint) IS NULL OR account_id = CAST(#{accountId} AS bigint))
             GROUP BY 1
            """)
    List<Map<String, Object>> dailyReplies(@Param("ownerId") long ownerId,
                                           @Param("from") OffsetDateTime from,
                                           @Param("to") OffsetDateTime to,
                                           @Param("accountId") Long accountId,
                                           @Param("zone") String zone);

    /** 按模板：sent 只算已尝试投递；回复 = 该公司在该次受理之后到达的入站回复（按作业计）。 */
    @Select("""
            SELECT t.id AS id, t.template_name AS name,
                   COUNT(*) AS sent,
                   COUNT(*) FILTER (WHERE j.status = 'ACCEPTED') AS accepted,
                   COUNT(*) FILTER (WHERE j.status = 'ACCEPTED' AND EXISTS (
                       SELECT 1
                         FROM email_inbox_messages m
                        WHERE m.owner_id = j.owner_id
                          AND m.company_id = j.company_id
                          AND m.direction = 'INBOUND'
                          AND m.received_at > COALESCE(j.sent_at, j.created_at))) AS replies
              FROM email_send_jobs j
              JOIN email_templates t ON t.id = j.template_id AND t.owner_id = j.owner_id
             WHERE j.owner_id = #{ownerId}
               AND j.status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
               AND (CAST(#{from} AS timestamptz) IS NULL OR j.created_at >= CAST(#{from} AS timestamptz))
               AND (CAST(#{to} AS timestamptz) IS NULL OR j.created_at < CAST(#{to} AS timestamptz))
               AND (CAST(#{accountId} AS bigint) IS NULL OR j.account_id = CAST(#{accountId} AS bigint))
             GROUP BY t.id, t.template_name
            HAVING COUNT(*) > 0
             ORDER BY t.id
            """)
    List<Map<String, Object>> byTemplate(@Param("ownerId") long ownerId,
                                         @Param("from") OffsetDateTime from,
                                         @Param("to") OffsetDateTime to,
                                         @Param("accountId") Long accountId);

    /** 发信账号清单（含 0 发信账号，保证按账号表始终有时间段口径）。 */
    @Select("""
            SELECT id, email_address
              FROM email_accounts
             WHERE owner_id = #{ownerId}
               AND (CAST(#{accountId} AS bigint) IS NULL OR id = CAST(#{accountId} AS bigint))
             ORDER BY id
            """)
    List<Map<String, Object>> accounts(@Param("ownerId") long ownerId,
                                        @Param("accountId") Long accountId);

    /** 按账号的已尝试投递计数。 */
    @Select("""
            SELECT account_id AS account_id,
                   COUNT(*) FILTER (WHERE status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')) AS sent,
                   COUNT(*) FILTER (WHERE status = 'ACCEPTED') AS accepted,
                   COUNT(*) FILTER (WHERE status = 'FAILED') AS failed
              FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
               AND (CAST(#{from} AS timestamptz) IS NULL OR created_at >= CAST(#{from} AS timestamptz))
               AND (CAST(#{to} AS timestamptz) IS NULL OR created_at < CAST(#{to} AS timestamptz))
               AND (CAST(#{accountId} AS bigint) IS NULL OR account_id = CAST(#{accountId} AS bigint))
             GROUP BY account_id
            """)
    List<Map<String, Object>> byAccountJobs(@Param("ownerId") long ownerId,
                                             @Param("from") OffsetDateTime from,
                                             @Param("to") OffsetDateTime to,
                                             @Param("accountId") Long accountId);

    /**
     * 转化漏斗：公司到达段位 = max(lead_status 段位, 商机最高段位, 已联系 1, 已回复 2)。
     * 阶段映射与 Mock T17 一致（Leads/Contacted/Replied/Qualified/RFQ/Quotation/Sample/Won）。
     */
    @Select("""
            WITH cohort AS (
                SELECT c.id, c.lead_status
                  FROM companies c
                 WHERE c.owner_id = #{ownerId}
                   AND c.archived_at IS NULL
                   AND (CAST(#{from} AS timestamptz) IS NULL OR c.created_at >= CAST(#{from} AS timestamptz))
                   AND (CAST(#{to} AS timestamptz) IS NULL OR c.created_at < CAST(#{to} AS timestamptz))
                   AND (CAST(#{country} AS varchar) IS NULL OR c.country_code = CAST(#{country} AS varchar))
                   AND (CAST(#{source} AS varchar) IS NULL OR c.source = CAST(#{source} AS varchar))
                   AND (CAST(#{grade} AS varchar) IS NULL
                        OR (CAST(#{grade} AS varchar) = 'UNKNOWN' AND c.lead_grade IS NULL)
                        OR c.lead_grade = CAST(#{grade} AS varchar))
            ), opp AS (
                SELECT o.company_id,
                       MAX(CASE o.stage
                               WHEN 'NEW_LEAD' THEN 0
                               WHEN 'CONTACTED' THEN 1
                               WHEN 'REPLIED' THEN 2
                               WHEN 'QUALIFIED' THEN 3
                               WHEN 'RFQ_RECEIVED' THEN 4
                               WHEN 'QUOTATION_SENT' THEN 5
                               WHEN 'SAMPLE_REQUESTED' THEN 6
                               WHEN 'SAMPLE_SENT' THEN 6
                               WHEN 'NEGOTIATION' THEN 6
                               WHEN 'WON' THEN 7
                               ELSE -1
                           END) AS reach
                  FROM opportunities o
                  JOIN cohort ch ON ch.id = o.company_id
                 WHERE o.owner_id = #{ownerId}
                 GROUP BY o.company_id
            ), mail AS (
                SELECT j.company_id
                  FROM email_send_jobs j
                  JOIN cohort ch ON ch.id = j.company_id
                 WHERE j.owner_id = #{ownerId} AND j.status = 'ACCEPTED'
                 GROUP BY j.company_id
            ), reply AS (
                SELECT m.company_id
                  FROM email_inbox_messages m
                  JOIN cohort ch ON ch.id = m.company_id
                 WHERE m.owner_id = #{ownerId} AND m.direction = 'INBOUND'
                 GROUP BY m.company_id
            ), scored AS (
                SELECT ch.lead_status,
                       GREATEST(
                           COALESCE(CASE ch.lead_status
                                        WHEN 'NEW' THEN 0
                                        WHEN 'VERIFIED' THEN 0
                                        WHEN 'CONTACTED' THEN 1
                                        WHEN 'REPLIED' THEN 2
                                        WHEN 'QUALIFIED' THEN 3
                                        WHEN 'INTERESTED' THEN 4
                                        WHEN 'QUOTATION' THEN 5
                                        WHEN 'SAMPLE' THEN 6
                                        WHEN 'NEGOTIATION' THEN 6
                                        WHEN 'WON' THEN 7
                                        ELSE NULL
                                    END, 0),
                           COALESCE(opp.reach, -1),
                           CASE WHEN mail.company_id IS NULL THEN -1 ELSE 1 END,
                           CASE WHEN reply.company_id IS NULL THEN -1 ELSE 2 END) AS reach
                  FROM cohort ch
                  LEFT JOIN opp ON opp.company_id = ch.id
                  LEFT JOIN mail ON mail.company_id = ch.id
                  LEFT JOIN reply ON reply.company_id = ch.id
            )
            SELECT COUNT(*) FILTER (WHERE reach >= 0) AS s0,
                   COUNT(*) FILTER (WHERE reach >= 1) AS s1,
                   COUNT(*) FILTER (WHERE reach >= 2) AS s2,
                   COUNT(*) FILTER (WHERE reach >= 3) AS s3,
                   COUNT(*) FILTER (WHERE reach >= 4) AS s4,
                   COUNT(*) FILTER (WHERE reach >= 5) AS s5,
                   COUNT(*) FILTER (WHERE reach >= 6) AS s6,
                   COUNT(*) FILTER (WHERE reach >= 7) AS s7,
                   COUNT(*) FILTER (WHERE lead_status = 'LOST') AS off_lost,
                   COUNT(*) FILTER (WHERE lead_status = 'NURTURE') AS off_nurture,
                   COUNT(*) FILTER (WHERE lead_status = 'DO_NOT_CONTACT') AS off_do_not_contact
              FROM scored
            """)
    Map<String, Object> conversionFunnel(@Param("ownerId") long ownerId,
                                         @Param("from") OffsetDateTime from,
                                         @Param("to") OffsetDateTime to,
                                         @Param("country") String country,
                                         @Param("source") String source,
                                         @Param("grade") String grade);

    /** 转化按等级：leads 与 won（到达 Won 段）分别计数，未评级为 null 归入 Unknown。 */
    @Select("""
            WITH cohort AS (
                SELECT c.id, c.lead_status, c.lead_grade
                  FROM companies c
                 WHERE c.owner_id = #{ownerId}
                   AND c.archived_at IS NULL
                   AND (CAST(#{from} AS timestamptz) IS NULL OR c.created_at >= CAST(#{from} AS timestamptz))
                   AND (CAST(#{to} AS timestamptz) IS NULL OR c.created_at < CAST(#{to} AS timestamptz))
                   AND (CAST(#{country} AS varchar) IS NULL OR c.country_code = CAST(#{country} AS varchar))
                   AND (CAST(#{source} AS varchar) IS NULL OR c.source = CAST(#{source} AS varchar))
                   AND (CAST(#{grade} AS varchar) IS NULL
                        OR (CAST(#{grade} AS varchar) = 'UNKNOWN' AND c.lead_grade IS NULL)
                        OR c.lead_grade = CAST(#{grade} AS varchar))
            ), opp AS (
                SELECT o.company_id,
                       MAX(CASE o.stage
                               WHEN 'NEW_LEAD' THEN 0
                               WHEN 'CONTACTED' THEN 1
                               WHEN 'REPLIED' THEN 2
                               WHEN 'QUALIFIED' THEN 3
                               WHEN 'RFQ_RECEIVED' THEN 4
                               WHEN 'QUOTATION_SENT' THEN 5
                               WHEN 'SAMPLE_REQUESTED' THEN 6
                               WHEN 'SAMPLE_SENT' THEN 6
                               WHEN 'NEGOTIATION' THEN 6
                               WHEN 'WON' THEN 7
                               ELSE -1
                           END) AS reach
                  FROM opportunities o
                  JOIN cohort ch ON ch.id = o.company_id
                 WHERE o.owner_id = #{ownerId}
                 GROUP BY o.company_id
            ), mail AS (
                SELECT j.company_id
                  FROM email_send_jobs j
                  JOIN cohort ch ON ch.id = j.company_id
                 WHERE j.owner_id = #{ownerId} AND j.status = 'ACCEPTED'
                 GROUP BY j.company_id
            ), reply AS (
                SELECT m.company_id
                  FROM email_inbox_messages m
                  JOIN cohort ch ON ch.id = m.company_id
                 WHERE m.owner_id = #{ownerId} AND m.direction = 'INBOUND'
                 GROUP BY m.company_id
            ), scored AS (
                SELECT ch.lead_grade,
                       GREATEST(
                           COALESCE(CASE ch.lead_status
                                        WHEN 'NEW' THEN 0
                                        WHEN 'VERIFIED' THEN 0
                                        WHEN 'CONTACTED' THEN 1
                                        WHEN 'REPLIED' THEN 2
                                        WHEN 'QUALIFIED' THEN 3
                                        WHEN 'INTERESTED' THEN 4
                                        WHEN 'QUOTATION' THEN 5
                                        WHEN 'SAMPLE' THEN 6
                                        WHEN 'NEGOTIATION' THEN 6
                                        WHEN 'WON' THEN 7
                                        ELSE NULL
                                    END, 0),
                           COALESCE(opp.reach, -1),
                           CASE WHEN mail.company_id IS NULL THEN -1 ELSE 1 END,
                           CASE WHEN reply.company_id IS NULL THEN -1 ELSE 2 END) AS reach
                  FROM cohort ch
                  LEFT JOIN opp ON opp.company_id = ch.id
                  LEFT JOIN mail ON mail.company_id = ch.id
                  LEFT JOIN reply ON reply.company_id = ch.id
            )
            SELECT lead_grade AS grade, COUNT(*) AS leads,
                   COUNT(*) FILTER (WHERE reach >= 7) AS won
              FROM scored
             GROUP BY lead_grade
            """)
    List<Map<String, Object>> conversionByGrade(@Param("ownerId") long ownerId,
                                                @Param("from") OffsetDateTime from,
                                                @Param("to") OffsetDateTime to,
                                                @Param("country") String country,
                                                @Param("source") String source,
                                                @Param("grade") String grade);
}
