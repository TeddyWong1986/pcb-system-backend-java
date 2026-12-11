package com.pcb.leadintelligence.customs.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.customs.domain.TradeRecord;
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
 * {@code trade_records} Mapper：只写 SQL。
 *
 * <p>列表查询把派生列（公司名、公司归档）内联进同一条 SELECT——按页一次性算出，
 * 不按行发查询（API-CONTRACT §4.2 查询预算，J20/Q-31）。
 *
 * <p>筛选条件用「null = 未传」三态表达：keyword/hsCode/country/link/relevance/companyId/days
 * 均为 null 时表示不过滤。分页与计数共用 {@link #WHERE_CLAUSE}，保证列表、统计与公司 Tab 同口径。
 */
@Mapper
public interface TradeRecordMapper extends BaseMapper<TradeRecord> {

    /** 列表 SELECT 列（含派生公司名/归档）。 */
    String SELECT_WITH_DERIVED = """
            SELECT tr.id, tr.owner_id, tr.importer, tr.importer_domain, tr.exporter,
                   tr.hs_code, tr.hs_version, tr.description, tr.pcb_relevance,
                   tr.shipment_date, tr.quantity, tr.quantity_unit, tr.weight, tr.weight_unit,
                   tr.value, tr.currency, tr.origin_country, tr.destination_country,
                   tr.provider, tr.source_record_id, tr.company_id,
                   co.company_name AS company_name,
                   (co.archived_at IS NOT NULL) AS company_archived,
                   tr.linked_by, tr.linked_at, tr.imported_at, tr.import_id
            FROM trade_records tr
            LEFT JOIN companies co ON co.id = tr.company_id AND co.owner_id = tr.owner_id
            """;

    String WHERE_CLAUSE = """
            <where>
              tr.owner_id = #{ownerId}
              <if test="companyId != null">
                AND tr.company_id = #{companyId}
              </if>
              <if test="keyword != null and keyword != ''">
                AND (tr.importer ILIKE '%' || #{keyword} || '%'
                  OR tr.exporter ILIKE '%' || #{keyword} || '%'
                  OR tr.description ILIKE '%' || #{keyword} || '%'
                  OR tr.source_record_id ILIKE '%' || #{keyword} || '%'
                  OR co.company_name ILIKE '%' || #{keyword} || '%')
              </if>
              <if test="hsCode != null and hsCode != ''">
                AND tr.hs_code ILIKE #{hsCode} || '%'
              </if>
              <if test="country != null and country != ''">
                AND (tr.origin_country = #{country} OR tr.destination_country = #{country})
              </if>
              <if test="link != null and link != ''">
                <choose>
                  <when test="link == 'LINKED'">AND tr.company_id IS NOT NULL</when>
                  <when test="link == 'UNLINKED'">AND tr.company_id IS NULL</when>
                </choose>
              </if>
              <if test="relevance != null and relevance != ''">
                AND tr.pcb_relevance = #{relevance}
              </if>
              <if test="days != null">
                AND tr.shipment_date >= (CURRENT_DATE - #{days})
              </if>
            </where>
            """;

    /**
     * 分页查询交易行（含派生公司名/归档）。
     *
     * @param orderBy 服务层按白名单映射好的 ORDER BY 片段（不含用户原文）
     */
    @Select("<script>" + SELECT_WITH_DERIVED + WHERE_CLAUSE + " ${orderBy}" +
            " LIMIT #{limit} OFFSET #{offset}" + "</script>")
    List<TradeRecord> pageRows(@Param("ownerId") Long ownerId,
                               @Param("companyId") Long companyId,
                               @Param("keyword") String keyword,
                               @Param("hsCode") String hsCode,
                               @Param("country") String country,
                               @Param("link") String link,
                               @Param("relevance") String relevance,
                               @Param("days") Integer days,
                               @Param("orderBy") String orderBy,
                               @Param("limit") int limit,
                               @Param("offset") int offset);

    /**
     * 统计：当前筛选条件下的 total / linked / unlinked / pcbHs / unknownValue / currencies。
     * 一条聚合 SELECT 完成，与分页无关（契约 TradeRecordStats 口径）。
     * 不同币种不汇总（DATA-SOURCE §5）：currencies 只列出现的币种代码。
     */
    @Select("<script>" +
            "SELECT COUNT(*) AS total, " +
            "  COUNT(*) FILTER (WHERE tr.company_id IS NOT NULL) AS linked, " +
            "  COUNT(*) FILTER (WHERE tr.company_id IS NULL) AS unlinked, " +
            "  COUNT(*) FILTER (WHERE tr.pcb_relevance = 'PCB_HS') AS pcb_hs, " +
            "  COUNT(*) FILTER (WHERE tr.value IS NULL) AS unknown_value, " +
            "  COALESCE(string_agg(DISTINCT tr.currency, ','), '') AS currencies " +
            "FROM trade_records tr " +
            "LEFT JOIN companies co ON co.id = tr.company_id AND co.owner_id = tr.owner_id " +
            WHERE_CLAUSE +
            "</script>")
    TradeStatsAggregate aggregateStats(@Param("ownerId") Long ownerId,
                                       @Param("companyId") Long companyId,
                                       @Param("keyword") String keyword,
                                       @Param("hsCode") String hsCode,
                                       @Param("country") String country,
                                       @Param("link") String link,
                                       @Param("relevance") String relevance,
                                       @Param("days") Integer days);

    /** 单条详情（含派生公司名/归档）。 */
    @Select(SELECT_WITH_DERIVED + " WHERE tr.owner_id = #{ownerId} AND tr.id = #{id}")
    TradeRecord findById(@Param("ownerId") Long ownerId, @Param("id") long id);

    /** 公司交易汇总：total / pcbHs / lastPcb / unknownValue。 */
    @Select("""
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE tr.pcb_relevance = 'PCB_HS') AS pcb_hs,
                   MAX(tr.shipment_date) FILTER (WHERE tr.pcb_relevance = 'PCB_HS') AS last_pcb,
                   COUNT(*) FILTER (WHERE tr.value IS NULL) AS unknown_value
              FROM trade_records tr
             WHERE tr.owner_id = #{ownerId} AND tr.company_id = #{companyId}
            """)
    CompanyTradeAggregate aggregateByCompany(@Param("ownerId") Long ownerId,
                                             @Param("companyId") Long companyId);

    /** 按币种汇总金额（不同币种不汇总，DATA-SOURCE §5）。 */
    @Select("""
            SELECT tr.currency AS currency, SUM(tr.value) AS total
              FROM trade_records tr
             WHERE tr.owner_id = #{ownerId} AND tr.company_id = #{companyId}
               AND tr.value IS NOT NULL AND tr.currency IS NOT NULL
             GROUP BY tr.currency
            """)
    List<CurrencySum> sumByCurrency(@Param("ownerId") Long ownerId,
                                    @Param("companyId") Long companyId);

    /** 按幂等键找回已导入的批次（重放判定用）。 */
    @Select("""
            SELECT id, status, imported FROM import_batches
             WHERE owner_id = #{ownerId} AND idempotency_key = #{key}
             LIMIT 1
            """)
    BatchReplay findBatchByIdempotencyKey(@Param("ownerId") Long ownerId, @Param("key") String key);

    /** 插入导入批次（PROCESSING；计数在导入结束时回写）。 */
    @Insert("""
            INSERT INTO import_batches
                (id, owner_id, type, label, file_name, total, imported, created_at,
                 status, rule_version, entity, source, license, by_user_id, encoding,
                 idempotency_key, delimiter)
            VALUES
                (#{id}, #{ownerId}, 'CSV', #{fileName}, #{fileName}, #{total}, 0, now(),
                 'PROCESSING', #{ruleVersion}, 'Trade records', #{source}, #{license},
                 #{byUserId}, 'UTF-8', #{idempotencyKey}, #{delimiter})
            """)
    void insertBatch(@Param("id") Long id,
                     @Param("ownerId") Long ownerId,
                     @Param("fileName") String fileName,
                     @Param("total") int total,
                     @Param("ruleVersion") String ruleVersion,
                     @Param("source") String source,
                     @Param("license") String license,
                     @Param("byUserId") Long byUserId,
                     @Param("idempotencyKey") String idempotencyKey,
                     @Param("delimiter") String delimiter);

    /** 回写批次结果（imported 为实际落库行数；状态由行级结果推导）。 */
    @Update("""
            UPDATE import_batches
               SET imported = #{imported}, status = #{status}, finished_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    void finishBatch(@Param("id") Long id,
                     @Param("ownerId") Long ownerId,
                     @Param("imported") int imported,
                     @Param("status") String status);

    /** 插入 import_batch_rows 行级账本。 */
    @Insert("""
            INSERT INTO import_batch_rows
                (id, owner_id, batch_id, row_no, label, outcome, message, company_id, values, created_at)
            VALUES
                (#{id}, #{ownerId}, #{batchId}, #{rowNo}, #{label}, #{outcome}, #{message},
                 #{companyId}, CAST(#{values} AS JSONB), now())
            """)
    void insertBatchRow(@Param("id") Long id,
                        @Param("ownerId") Long ownerId,
                        @Param("batchId") Long batchId,
                        @Param("rowNo") int rowNo,
                        @Param("label") String label,
                        @Param("outcome") String outcome,
                        @Param("message") String message,
                        @Param("companyId") Long companyId,
                        @Param("values") String values);

    /**
     * 插入交易记录；同一 Owner 同一来源记录 ID 已存在时静默跳过（并发去重）。
     *
     * <p>唯一索引 {@code uk_trade_records_source} 只覆盖 {@code source_record_id IS NOT NULL}，
     * 因此这里用同样的谓词做冲突目标推断。返回 0 表示该来源记录已存在。
     */
    @Insert("""
            INSERT INTO trade_records
                (id, owner_id, importer, importer_domain, exporter, hs_code, hs_version,
                 description, pcb_relevance, shipment_date, quantity, quantity_unit,
                 weight, weight_unit, value, currency, origin_country, destination_country,
                 provider, source_record_id, company_id, linked_by, linked_at,
                 imported_at, import_id)
            VALUES
                (#{record.id}, #{record.ownerId}, #{record.importer}, #{record.importerDomain},
                 #{record.exporter}, #{record.hsCode}, #{record.hsVersion}, #{record.description},
                 #{record.pcbRelevance}, #{record.shipmentDate}, #{record.quantity},
                 #{record.quantityUnit}, #{record.weight}, #{record.weightUnit}, #{record.value},
                 #{record.currency}, #{record.originCountry}, #{record.destinationCountry},
                 #{record.provider}, #{record.sourceRecordId}, #{record.companyId},
                 #{record.linkedBy}, #{record.linkedAt}, #{record.importedAt}, #{record.importId})
            ON CONFLICT (owner_id, source_record_id) WHERE source_record_id IS NOT NULL DO NOTHING
            """)
    int insertIgnore(@Param("record") TradeRecord record);

    /** 关联公司（手动关联，证据必填由服务层校验）。 */
    @Update("""
            UPDATE trade_records
               SET company_id = #{companyId}, linked_by = 'MANUAL', linked_at = #{linkedAt}
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    int link(@Param("ownerId") Long ownerId, @Param("id") long id,
             @Param("companyId") Long companyId,
             @Param("linkedAt") OffsetDateTime linkedAt);

    /** 取消关联。 */
    @Update("""
            UPDATE trade_records
               SET company_id = NULL, linked_by = NULL, linked_at = NULL
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    int unlink(@Param("ownerId") Long ownerId, @Param("id") long id);

    /** 聚合统计投影。 */
    record TradeStatsAggregate(long total, long linked, long unlinked, long pcbHs,
                               long unknownValue, String currencies) {
    }

    /** 公司交易汇总投影。 */
    record CompanyTradeAggregate(long total, long pcbHs, LocalDate lastPcb, long unknownValue) {
    }

    /** 按币种金额投影。 */
    record CurrencySum(String currency, BigDecimal total) {
    }

    /** 幂等重放投影。 */
    record BatchReplay(long id, String status, int imported) {
    }
}
