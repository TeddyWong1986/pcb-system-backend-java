package com.pcb.leadintelligence.sales.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * RFQ Mapper（rfqs，迁移 V20，J22）。
 *
 * <p>「同一封邮件只能建一张 RFQ」由数据库部分唯一索引
 * {@code uk_rfqs_owner_source_email} 兜底：应用层先查一次给出明确的 409，
 * 并发下仍由索引保证不会落两行（捕获唯一约束冲突后回查已有编号）。
 *
 * <p>规格 JSONB 以 {@code CAST(spec AS text)} 取出，由服务层用 Jackson 解析成
 * {@code PcbSpecView}；未知字段保持 null，不做默认值填充。
 */
@Mapper
public interface RfqMapper {

    @Select("SELECT 'RFQ-' || to_char(now(), 'YYYY') || '-' || lpad(nextval('seq_sales_rfq_code')::text, 4, '0')")
    String nextCode();

    @Select("""
            SELECT r.id AS id, r.code AS code, r.company_id AS company_id, r.contact_id AS contact_id,
                   r.opportunity_id AS opportunity_id, r.product AS product,
                   CAST(r.spec AS text) AS spec, r.quantity AS quantity,
                   r.delivery_date AS delivery_date, r.status AS status,
                   r.received_at AS received_at, r.source_email_id AS source_email_id,
                   r.note AS note, r.version AS version,
                   c.company_name AS company_name, ct.full_name AS contact_name,
                   o.code AS opportunity_code, o.name AS opportunity_name
              FROM rfqs r
              LEFT JOIN companies c ON c.id = r.company_id AND c.owner_id = r.owner_id
              LEFT JOIN contacts ct ON ct.id = r.contact_id AND ct.owner_id = r.owner_id
              LEFT JOIN opportunities o ON o.id = r.opportunity_id AND o.owner_id = r.owner_id
             WHERE r.owner_id = #{ownerId}
               AND (CAST(#{keyword} AS varchar) IS NULL OR r.code ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR ct.full_name ILIKE '%' || #{keyword} || '%'
                    OR CAST(r.spec AS text) ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{status} AS varchar) IS NULL OR r.status = #{status})
               AND (CAST(#{companyId} AS bigint) IS NULL OR r.company_id = #{companyId})
             ORDER BY ${orderBy}
             LIMIT #{size} OFFSET #{offset}
            """)
    List<Row> page(@Param("ownerId") long ownerId,
                   @Param("keyword") String keyword,
                   @Param("status") String status,
                   @Param("companyId") Long companyId,
                   @Param("orderBy") String orderBy,
                   @Param("size") int size,
                   @Param("offset") long offset);

    /** 与 {@link #page} 同过滤条件的状态计数（状态页签的 count）。 */
    @Select("""
            SELECT r.status AS status, COUNT(*) AS cnt
              FROM rfqs r
              LEFT JOIN companies c ON c.id = r.company_id AND c.owner_id = r.owner_id
              LEFT JOIN contacts ct ON ct.id = r.contact_id AND ct.owner_id = r.owner_id
             WHERE r.owner_id = #{ownerId}
               AND (CAST(#{keyword} AS varchar) IS NULL OR r.code ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR ct.full_name ILIKE '%' || #{keyword} || '%'
                    OR CAST(r.spec AS text) ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{companyId} AS bigint) IS NULL OR r.company_id = #{companyId})
             GROUP BY r.status
            """)
    List<StatusCountRow> statusCounts(@Param("ownerId") long ownerId,
                                      @Param("keyword") String keyword,
                                      @Param("companyId") Long companyId);

    @Select("""
            SELECT r.id AS id, r.code AS code, r.company_id AS company_id, r.contact_id AS contact_id,
                   r.opportunity_id AS opportunity_id, r.product AS product,
                   CAST(r.spec AS text) AS spec, r.quantity AS quantity,
                   r.delivery_date AS delivery_date, r.status AS status,
                   r.received_at AS received_at, r.source_email_id AS source_email_id,
                   r.note AS note, r.version AS version,
                   c.company_name AS company_name, ct.full_name AS contact_name,
                   o.code AS opportunity_code, o.name AS opportunity_name
              FROM rfqs r
              LEFT JOIN companies c ON c.id = r.company_id AND c.owner_id = r.owner_id
              LEFT JOIN contacts ct ON ct.id = r.contact_id AND ct.owner_id = r.owner_id
              LEFT JOIN opportunities o ON o.id = r.opportunity_id AND o.owner_id = r.owner_id
             WHERE r.owner_id = #{ownerId} AND r.code = #{code}
            """)
    Row findByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    /** 来源邮件去重检查（返回已存在的 RFQ 编号）。 */
    @Select("SELECT code FROM rfqs WHERE owner_id = #{ownerId} AND source_email_id = #{emailId}")
    String findCodeBySourceEmail(@Param("ownerId") long ownerId, @Param("emailId") long emailId);

    @Select("SELECT id FROM rfqs WHERE owner_id = #{ownerId} AND code = #{code}")
    Long findIdByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    /** 某商机下的全部 RFQ（商机抽屉的 rfqList）。 */
    @Select("""
            SELECT r.id AS id, r.code AS code, r.company_id AS company_id, r.contact_id AS contact_id,
                   r.opportunity_id AS opportunity_id, r.product AS product,
                   CAST(r.spec AS text) AS spec, r.quantity AS quantity,
                   r.delivery_date AS delivery_date, r.status AS status,
                   r.received_at AS received_at, r.source_email_id AS source_email_id,
                   r.note AS note, r.version AS version,
                   c.company_name AS company_name, ct.full_name AS contact_name,
                   o.code AS opportunity_code, o.name AS opportunity_name
              FROM rfqs r
              LEFT JOIN companies c ON c.id = r.company_id AND c.owner_id = r.owner_id
              LEFT JOIN contacts ct ON ct.id = r.contact_id AND ct.owner_id = r.owner_id
              LEFT JOIN opportunities o ON o.id = r.opportunity_id AND o.owner_id = r.owner_id
             WHERE r.owner_id = #{ownerId}
               AND r.opportunity_id = (SELECT id FROM opportunities
                                        WHERE owner_id = #{ownerId} AND code = #{opportunityCode})
             ORDER BY r.received_at DESC, r.code
            """)
    List<Row> findByOpportunityCode(@Param("ownerId") long ownerId,
                                    @Param("opportunityCode") String opportunityCode);

    /** 某一页 RFQ 的报价编号（批量，避免按行查询）。 */
    @Select("""
            <script>
            SELECT r.code AS rfq_code, q.code AS quotation_code
              FROM quotations q
              JOIN rfqs r ON r.id = q.rfq_id AND r.owner_id = q.owner_id
             WHERE q.owner_id = #{ownerId}
               AND r.code IN <foreach collection='codes' item='code' open='(' separator=',' close=')'>#{code}</foreach>
             ORDER BY q.code
            </script>
            """)
    List<QuoteCodeRow> quoteCodes(@Param("ownerId") long ownerId,
                                  @Param("codes") List<String> codes);

    @Insert("""
            INSERT INTO rfqs (id, owner_id, code, company_id, contact_id, opportunity_id, product, spec,
                              quantity, delivery_date, status, received_at, source_email_id, note,
                              version, created_at, updated_at)
            VALUES (#{id}, #{ownerId}, #{code}, #{companyId}, #{contactId}, #{opportunityId}, #{product},
                    CAST(#{spec} AS JSONB), #{quantity}, #{deliveryDate}, #{status}, #{receivedAt},
                    #{sourceEmailId}, #{note}, #{version}, #{createdAt}, #{updatedAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("code") String code,
               @Param("companyId") long companyId,
               @Param("contactId") Long contactId,
               @Param("opportunityId") Long opportunityId,
               @Param("product") String product,
               @Param("spec") String spec,
               @Param("quantity") int quantity,
               @Param("deliveryDate") LocalDate deliveryDate,
               @Param("status") String status,
               @Param("receivedAt") OffsetDateTime receivedAt,
               @Param("sourceEmailId") Long sourceEmailId,
               @Param("note") String note,
               @Param("version") long version,
               @Param("createdAt") OffsetDateTime createdAt,
               @Param("updatedAt") OffsetDateTime updatedAt);

    @Update("""
            UPDATE rfqs
               SET product = #{product}, spec = CAST(#{spec} AS JSONB), quantity = #{quantity},
                   delivery_date = #{deliveryDate}, status = #{status}, note = #{note},
                   version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("id") long id,
                          @Param("ownerId") long ownerId,
                          @Param("expectedVersion") long expectedVersion,
                          @Param("product") String product,
                          @Param("spec") String spec,
                          @Param("quantity") int quantity,
                          @Param("deliveryDate") LocalDate deliveryDate,
                          @Param("status") String status,
                          @Param("note") String note,
                          @Param("updatedAt") OffsetDateTime updatedAt);

    /** 报价发出后由系统推进 RFQ 状态（NEW/REVIEWING → QUOTED）。 */
    @Update("""
            UPDATE rfqs
               SET status = #{status}, version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId} AND status IN ('NEW', 'REVIEWING')
            """)
    int advanceStatus(@Param("id") long id,
                      @Param("ownerId") long ownerId,
                      @Param("status") String status,
                      @Param("updatedAt") OffsetDateTime updatedAt);

    /** RFQ 行投影（列顺序与 SQL 一致）。 */
    record Row(Long id, String code, Long companyId, Long contactId, Long opportunityId,
               String product, String spec, Integer quantity, LocalDate deliveryDate, String status,
               OffsetDateTime receivedAt, Long sourceEmailId, String note, Long version,
               String companyName, String contactName, String opportunityCode,
               String opportunityName) {
    }

    record StatusCountRow(String status, long cnt) {
    }

    record QuoteCodeRow(String rfqCode, String quotationCode) {
    }
}

