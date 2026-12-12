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
 * 报价 Mapper（quotations + quotation_versions，迁移 V20，J22）。
 *
 * <p>{@code EXPIRED} 不落库：读取时用 {@code valid_until < CURRENT_DATE} 从 {@code SENT} 派生
 * （TBD-18）。因此筛选、页签计数与分页共用同一个 {@code eff_status} 表达式，
 * 避免「列表显示 EXPIRED、按 SENT 筛选却查得到」这类不一致。
 *
 * <p>金额按币种分组汇总（{@code GROUP BY eff_status, currency}），不同币种永不相加。
 */
@Mapper
public interface QuotationMapper {

    /** 带派生状态的公共投影（{@code eff_status} 在 WHERE/ORDER BY 中可引用）。 */
    String SELECT_WITH_STATUS = """
            SELECT q.id AS id, q.code AS code, r.code AS rfq_code, q.company_id AS company_id,
                   q.opportunity_id AS opportunity_id,
                   o.code AS opportunity_code, q.product AS product, q.quantity AS quantity,
                   q.unit_price AS unit_price, q.currency AS currency, q.total_amount AS total_amount,
                   q.valid_until AS valid_until,
                   CASE WHEN q.status = 'SENT' AND q.valid_until < CURRENT_DATE THEN 'EXPIRED'
                        ELSE q.status END AS eff_status,
                   q.status AS stored_status, q.sent_at AS sent_at, q.job_id AS job_id,
                   q.created_at AS created_at, q.note AS note, q.version AS version,
                   c.company_name AS company_name
              FROM quotations q
              LEFT JOIN rfqs r ON r.id = q.rfq_id AND r.owner_id = q.owner_id
              LEFT JOIN opportunities o ON o.id = q.opportunity_id AND o.owner_id = q.owner_id
              LEFT JOIN companies c ON c.id = q.company_id AND c.owner_id = q.owner_id
             WHERE q.owner_id = #{ownerId}
            """;

    @Select("SELECT 'QT-' || to_char(now(), 'YYYY') || '-' || lpad(nextval('seq_sales_quotation_code')::text, 4, '0')")
    String nextCode();

    @Select("""
            """ + SELECT_WITH_STATUS + """
               AND (CAST(#{keyword} AS varchar) IS NULL OR q.code ILIKE '%' || #{keyword} || '%'
                    OR q.product ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR r.code ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{status} AS varchar) IS NULL
                    OR (CASE WHEN q.status = 'SENT' AND q.valid_until < CURRENT_DATE THEN 'EXPIRED'
                             ELSE q.status END) = #{status})
               AND (CAST(#{currency} AS varchar) IS NULL OR q.currency = #{currency})
             ORDER BY ${orderBy}
             LIMIT #{size} OFFSET #{offset}
            """)
    List<Row> page(@Param("ownerId") long ownerId,
                   @Param("keyword") String keyword,
                   @Param("status") String status,
                   @Param("currency") String currency,
                   @Param("orderBy") String orderBy,
                   @Param("size") int size,
                   @Param("offset") long offset);

    /** 派生状态 × 币种聚合：计数与金额各一格，供页签与「未结/已接受」币种汇总使用。 */
    @Select("""
            SELECT CASE WHEN q.status = 'SENT' AND q.valid_until < CURRENT_DATE THEN 'EXPIRED'
                        ELSE q.status END AS eff_status,
                   q.currency AS currency, COUNT(*) AS cnt, SUM(q.total_amount) AS amount
              FROM quotations q
              LEFT JOIN rfqs r ON r.id = q.rfq_id AND r.owner_id = q.owner_id
              LEFT JOIN companies c ON c.id = q.company_id AND c.owner_id = q.owner_id
             WHERE q.owner_id = #{ownerId}
               AND (CAST(#{keyword} AS varchar) IS NULL OR q.code ILIKE '%' || #{keyword} || '%'
                    OR q.product ILIKE '%' || #{keyword} || '%'
                    OR c.company_name ILIKE '%' || #{keyword} || '%'
                    OR r.code ILIKE '%' || #{keyword} || '%')
               AND (CAST(#{currency} AS varchar) IS NULL OR q.currency = #{currency})
             GROUP BY 1, 2
            """)
    List<StatusCurrencyRow> aggregate(@Param("ownerId") long ownerId,
                                      @Param("keyword") String keyword,
                                      @Param("currency") String currency);

    @Select(SELECT_WITH_STATUS + " AND q.code = #{code}")
    Row findByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    @Select("SELECT id FROM quotations WHERE owner_id = #{ownerId} AND code = #{code}")
    Long findIdByCode(@Param("ownerId") long ownerId, @Param("code") String code);

    /** 某 RFQ 下的全部报价（RFQ 抽屉的 quoteList）。 */
    @Select(SELECT_WITH_STATUS + " AND q.rfq_id = (SELECT id FROM rfqs WHERE owner_id = #{ownerId} AND code = #{rfqCode})"
            + " ORDER BY q.code")
    List<Row> findByRfqCode(@Param("ownerId") long ownerId, @Param("rfqCode") String rfqCode);

    /** 某商机下的全部报价（商机抽屉的 quoteList）。 */
    @Select(SELECT_WITH_STATUS + " AND q.opportunity_id = (SELECT id FROM opportunities WHERE owner_id = #{ownerId} AND code = #{oppCode})"
            + " ORDER BY q.code")
    List<Row> findByOpportunityCode(@Param("ownerId") long ownerId,
                                    @Param("oppCode") String oppCode);

    @Insert("""
            INSERT INTO quotations (id, owner_id, code, rfq_id, company_id, opportunity_id, product,
                                    quantity, unit_price, currency, total_amount, valid_until, status,
                                    sent_at, job_id, note, version, created_at, updated_at)
            VALUES (#{id}, #{ownerId}, #{code}, #{rfqId}, #{companyId}, #{opportunityId}, #{product},
                    #{quantity}, #{unitPrice}, #{currency}, #{totalAmount}, #{validUntil}, #{status},
                    #{sentAt}, #{jobId}, #{note}, #{version}, #{createdAt}, #{updatedAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("code") String code,
               @Param("rfqId") Long rfqId,
               @Param("companyId") long companyId,
               @Param("opportunityId") Long opportunityId,
               @Param("product") String product,
               @Param("quantity") int quantity,
               @Param("unitPrice") BigDecimal unitPrice,
               @Param("currency") String currency,
               @Param("totalAmount") BigDecimal totalAmount,
               @Param("validUntil") LocalDate validUntil,
               @Param("status") String status,
               @Param("sentAt") OffsetDateTime sentAt,
               @Param("jobId") Long jobId,
               @Param("note") String note,
               @Param("version") long version,
               @Param("createdAt") OffsetDateTime createdAt,
               @Param("updatedAt") OffsetDateTime updatedAt);

    /** 编辑（仅 DRAFT，服务层先判状态；版本条件用于 409 STALE_VERSION）。 */
    @Update("""
            UPDATE quotations
               SET product = #{product}, quantity = #{quantity}, unit_price = #{unitPrice},
                   currency = #{currency}, total_amount = #{totalAmount}, valid_until = #{validUntil},
                   note = #{note}, version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}
               AND status = 'DRAFT'
            """)
    int updateWithVersion(@Param("id") long id,
                          @Param("ownerId") long ownerId,
                          @Param("expectedVersion") long expectedVersion,
                          @Param("product") String product,
                          @Param("quantity") int quantity,
                          @Param("unitPrice") BigDecimal unitPrice,
                          @Param("currency") String currency,
                          @Param("totalAmount") BigDecimal totalAmount,
                          @Param("validUntil") LocalDate validUntil,
                          @Param("note") String note,
                          @Param("updatedAt") OffsetDateTime updatedAt);

    /** 状态变更（合法迁移由服务层矩阵判定）。 */
    @Update("""
            UPDATE quotations
               SET status = #{status}, sent_at = #{sentAt}, job_id = #{jobId},
                   version = version + 1, updated_at = #{updatedAt}
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateStatus(@Param("id") long id,
                     @Param("ownerId") long ownerId,
                     @Param("status") String status,
                     @Param("sentAt") OffsetDateTime sentAt,
                     @Param("jobId") Long jobId,
                     @Param("updatedAt") OffsetDateTime updatedAt);

    /** 不可变版本快照（创建/编辑各一行）；历史追溯由它重建。 */
    @Insert("""
            INSERT INTO quotation_versions (id, owner_id, quotation_id, version, status, total_amount,
                                            snapshot, created_at)
            VALUES (#{id}, #{ownerId}, #{quotationId}, #{version}, #{status}, #{totalAmount},
                    CAST(#{snapshot} AS JSONB), #{createdAt})
            """)
    int insertVersion(@Param("id") long id,
                      @Param("ownerId") long ownerId,
                      @Param("quotationId") long quotationId,
                      @Param("version") int version,
                      @Param("status") String status,
                      @Param("totalAmount") BigDecimal totalAmount,
                      @Param("snapshot") String snapshot,
                      @Param("createdAt") OffsetDateTime createdAt);

    @Select("""
            SELECT version, status, total_amount, CAST(snapshot AS text) AS snapshot, created_at
              FROM quotation_versions
             WHERE owner_id = #{ownerId} AND quotation_id = #{quotationId}
             ORDER BY version DESC
            """)
    List<VersionRow> findVersions(@Param("ownerId") long ownerId,
                                  @Param("quotationId") long quotationId);

    /** 报价行投影（列顺序与 {@link #SELECT_WITH_STATUS} 一致）。 */
    record Row(Long id, String code, String rfqCode, Long companyId, Long opportunityId,
               String opportunityCode, String product, Integer quantity, BigDecimal unitPrice,
               String currency, BigDecimal totalAmount, LocalDate validUntil, String effStatus,
               String storedStatus, OffsetDateTime sentAt, Long jobId, OffsetDateTime createdAt,
               String note, Long version, String companyName) {
    }

    record StatusCurrencyRow(String effStatus, String currency, long cnt, BigDecimal amount) {
    }

    record VersionRow(Integer version, String status, BigDecimal totalAmount, String snapshot,
                      OffsetDateTime createdAt) {
    }
}
