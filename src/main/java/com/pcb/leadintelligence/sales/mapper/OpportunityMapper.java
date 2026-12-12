package com.pcb.leadintelligence.sales.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 商机 Mapper（opportunities，迁移 V20，J22）。
 *
 * <p>列表与统计各一条 SQL（{@code page} + {@code aggregate}），查询次数与行数无关；
 * 公司名/等级/归档态、联系人姓名、来源事件时间、RFQ/报价计数都在同一条 SELECT 里通过
 * JOIN 与标量子查询取回，避免按行再查（Q-31 查询预算）。
 *
 * <p>排序用 {@code ${orderBy}}：值只来自服务层的白名单 switch，不接受请求原样拼接
 * （未知字段在服务层已被 {@code UNSUPPORTED_SORT} 拒绝）。
 */
@Mapper
public interface OpportunityMapper {

    /** 对外业务编号（数据库序列，并发安全）。 */
    @Select("SELECT 'OPP-' || lpad(nextval('seq_sales_opportunity_code')::text, 4, '0')")
    String nextCode();

    @Select("""
            SELECT o.id AS id, o.code AS code, o.company_id AS company_id, o.contact_id AS contact_id,
                   o.name AS name, o.value AS value, o.currency AS currency, o.stage AS stage,
                   o.expected_close_date AS expected_close_date, o.closed_at AS closed_at,
                   o.lost_reason AS lost_reason, o.version AS version,
                   o.created_at AS created_at, o.updated_at AS updated_at,
                   c.company_name AS company_name, (c.archived_at IS NOT NULL) AS company_archived,
                   c.lead_grade AS lead_grade, c.country_code AS country_code,
                   c.lead_status AS lead_status,
                   ct.full_name AS contact_name,
                   GREATEST(o.updated_at, COALESCE(ev.last_at, o.updated_at)) AS last_activity_at,
                   (SELECT COUNT(*) FROM rfqs r
                     WHERE r.owner_id = o.owner_id AND r.opportunity_id = o.id) AS rfq_count,
                   (SELECT COUNT(*) FROM quotations q
                     WHERE q.owner_id = o.owner_id AND q.opportunity_id = o.id) AS quote_count
              FROM opportunities o
              LEFT JOIN companies c ON c.id = o.company_id AND c.owner_id = o.owner_id
              LEFT JOIN contacts ct ON ct.id = o.contact_id AND ct.owner_id = o.owner_id
              LEFT JOIN LATERAL (
                    SELECT MAX(e.occurred_at) AS last_at FROM sales_events e
                     WHERE e.owner_id = o.owner_id AND e.entity_type = 'opportunity'
                       AND e.entity_id = o.id) ev ON TRUE
             WHERE o.owner_id = #{ownerId}
               AND (CAST(#{includeArchived} AS boolean) OR c.archived_at IS NULL)
               AND (CAST(#{keyword} AS varchar) IS NULL OR o.code ILIKE '%' || #{keyword} || '%'
                    OR o.name ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR ct.full_name ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{stage} AS varchar) IS NULL OR o.stage = #{stage})
               AND (CAST(#{currency} AS varchar) IS NULL OR o.currency = #{currency})
               AND (CAST(#{companyId} AS bigint) IS NULL OR o.company_id = #{companyId})
             ORDER BY ${orderBy}
             LIMIT #{size} OFFSET #{offset}
            """)
    List<Row> page(@Param("ownerId") long ownerId,
                   @Param("includeArchived") boolean includeArchived,
                   @Param("keyword") String keyword,
                   @Param("stage") String stage,
                   @Param("currency") String currency,
                   @Param("companyId") Long companyId,
                   @Param("orderBy") String orderBy,
                   @Param("size") int size,
                   @Param("offset") long offset);

    /** 与 {@link #page} 同一过滤条件的阶段 × 币种聚合（总数也由 cnt 求和得出）。 */
    @Select("""
            SELECT o.stage AS stage, o.currency AS currency, SUM(o.value) AS sum_value,
                   COUNT(*) FILTER (WHERE o.value IS NULL) AS unvalued, COUNT(*) AS cnt
              FROM opportunities o
              LEFT JOIN companies c ON c.id = o.company_id AND c.owner_id = o.owner_id
              LEFT JOIN contacts ct ON ct.id = o.contact_id AND ct.owner_id = o.owner_id
             WHERE o.owner_id = #{ownerId}
               AND (CAST(#{includeArchived} AS boolean) OR c.archived_at IS NULL)
               AND (CAST(#{keyword} AS varchar) IS NULL OR o.code ILIKE '%' || #{keyword} || '%'
                    OR o.name ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR ct.full_name ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{stage} AS varchar) IS NULL OR o.stage = #{stage})
               AND (CAST(#{currency} AS varchar) IS NULL OR o.currency = #{currency})
               AND (CAST(#{companyId} AS bigint) IS NULL OR o.company_id = #{companyId})
             GROUP BY o.stage, o.currency
            """)
    List<StageCurrencyRow> aggregate(@Param("ownerId") long ownerId,
                                     @Param("includeArchived") boolean includeArchived,
                                     @Param("keyword") String keyword,
                                     @Param("stage") String stage,
                                     @Param("currency") String currency,
                                     @Param("companyId") Long companyId);

    /** 单个商机（对外编号定位，Owner 限定）。 */
    @Select("""
            SELECT o.id AS id, o.code AS code, o.company_id AS company_id, o.contact_id AS contact_id,
                   o.name AS name, o.value AS value, o.currency AS currency, o.stage AS stage,
                   o.expected_close_date AS expected_close_date, o.closed_at AS closed_at,
                   o.lost_reason AS lost_reason, o.version AS version,
                   o.created_at AS created_at, o.updated_at AS updated_at,
                   c.company_name AS company_name, (c.archived_at IS NOT NULL) AS company_archived,
                   c.lead_grade AS lead_grade, c.country_code AS country_code,
                   c.lead_status AS lead_status,
                   ct.full_name AS contact_name,
                   GREATEST(o.updated_at, COALESCE(ev.last_at, o.updated_at)) AS last_activity_at,
                   (SELECT COUNT(*) FROM rfqs r
                     WHERE r.owner_id = o.owner_id AND r.opportunity_id = o.id) AS rfq_count,
                   (SELECT COUNT(*) FROM quotations q
                     WHERE q.owner_id = o.owner_id AND q.opportunity_id = o.id) AS quote_count
              FROM opportunities o
              LEFT JOIN companies c ON c.id = o.company_id AND c.owner_id = o.owner_id
              LEFT JOIN contacts ct ON ct.id = o.contact_id AND ct.owner_id = o.owner_id
              LEFT JOIN LATERAL (
                    SELECT MAX(e.occurred_at) AS last_at FROM sales_events e
                     WHERE e.owner_id = o.owner_id AND e.entity_type = 'opportunity'
                       AND e.entity_id = o.id) ev ON TRUE
             WHERE o.owner_id = #{ownerId} AND o.code = #{code}
            """)
    Row findByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    /** 编号 → 数据库主键（RFQ/报价写入商机外键时使用）。 */
    @Select("SELECT id FROM opportunities WHERE owner_id = #{ownerId} AND code = #{code}")
    Long findIdByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    /** 轻量读取（联动推进阶段、报价赢单建议使用，不需要 JOIN 投影）。 */
    @Select("""
            SELECT id, code, company_id, contact_id, name, value, currency, stage, version
              FROM opportunities
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    BasicRow findById(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 公司最近一次活跃的未结束商机（Inbox → RFQ 预填时默认挂到它下面）。 */
    @Select("""
            SELECT code FROM opportunities
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
               AND stage NOT IN ('WON', 'LOST')
             ORDER BY updated_at DESC, code
             LIMIT 1
            """)
    String findLatestOpenCode(@Param("ownerId") long ownerId, @Param("companyId") long companyId);

    @Insert("""
            INSERT INTO opportunities (id, owner_id, code, company_id, contact_id, name, value, currency,
                                       stage, expected_close_date, closed_at, lost_reason, version,
                                       created_at, updated_at)
            VALUES (#{id}, #{ownerId}, #{code}, #{companyId}, #{contactId}, #{name}, #{value}, #{currency},
                    #{stage}, #{expectedCloseDate}, #{closedAt}, #{lostReason}, #{version},
                    #{createdAt}, #{updatedAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("code") String code,
               @Param("companyId") long companyId,
               @Param("contactId") Long contactId,
               @Param("name") String name,
               @Param("value") BigDecimal value,
               @Param("currency") String currency,
               @Param("stage") String stage,
               @Param("expectedCloseDate") LocalDate expectedCloseDate,
               @Param("closedAt") OffsetDateTime closedAt,
               @Param("lostReason") String lostReason,
               @Param("version") long version,
               @Param("createdAt") OffsetDateTime createdAt,
               @Param("updatedAt") OffsetDateTime updatedAt);

    /** 乐观锁更新：返回 0 = 版本冲突（{@code 409 / STALE_VERSION}）。 */
    @Update("""
            UPDATE opportunities
               SET name = #{name}, value = #{value}, currency = #{currency}, stage = #{stage},
                   expected_close_date = #{expectedCloseDate}, closed_at = #{closedAt},
                   lost_reason = #{lostReason}, contact_id = #{contactId},
                   version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("id") long id,
                          @Param("ownerId") long ownerId,
                          @Param("expectedVersion") long expectedVersion,
                          @Param("name") String name,
                          @Param("value") BigDecimal value,
                          @Param("currency") String currency,
                          @Param("stage") String stage,
                          @Param("expectedCloseDate") LocalDate expectedCloseDate,
                          @Param("closedAt") OffsetDateTime closedAt,
                          @Param("lostReason") String lostReason,
                          @Param("contactId") Long contactId,
                          @Param("updatedAt") OffsetDateTime updatedAt);

    /** 仅推进阶段（RFQ 建单、报价发出时的系统联动），同样带版本条件。 */
    @Update("""
            UPDATE opportunities
               SET stage = #{stage}, version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int advanceStage(@Param("id") long id,
                     @Param("ownerId") long ownerId,
                     @Param("stage") String stage,
                     @Param("updatedAt") OffsetDateTime updatedAt);

    /** 商机行投影（列顺序与 SQL 一致）。 */
    record Row(Long id, String code, Long companyId, Long contactId, String name, BigDecimal value,
               String currency, String stage, LocalDate expectedCloseDate, OffsetDateTime closedAt,
               String lostReason, Long version, OffsetDateTime createdAt, OffsetDateTime updatedAt,
               String companyName, Boolean companyArchived, String leadGrade, String countryCode,
               String leadStatus, String contactName, OffsetDateTime lastActivityAt,
               long rfqCount, long quoteCount) {
    }

    /** 阶段 × 币种聚合行。 */
    record StageCurrencyRow(String stage, String currency, BigDecimal sumValue, long unvalued,
                            long cnt) {
    }

    /** 轻量商机行（不含 JOIN 投影）。 */
    record BasicRow(Long id, String code, Long companyId, Long contactId, String name,
                    BigDecimal value, String currency, String stage, Long version) {
    }
}
