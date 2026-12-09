package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 原始记录持久化（API-07.04 数据中心）。采集 Worker 统一写本表，人工/导入动作才推进
 * companies；唯一键 {@code (task_id, provider_record_id)} 让同一条外部记录的重复投递
 * 只保留一份（幂等）。
 */
@Mapper
public interface RawRecordMapper extends BaseMapper<RawRecord> {

    /**
     * 落一条原始记录：冲突即视为同一外部记录的重复投递，不覆盖已落库的原始 JSON。
     *
     * @return 1=首次落库；0=同一 (task_id, provider_record_id) 已存在（重复投递）
     */
    @Insert("""
            INSERT INTO raw_data
                (id, owner_id, task_id, search_id, provider, source_type, source_url,
                 provider_record_id, keyword, country_code, collected_at, license_basis,
                 idempotency_key, processing_status, payload, created_at)
            VALUES
                (#{id}, #{ownerId}, #{taskId}, #{searchId}, #{provider}, #{sourceType}, #{sourceUrl},
                 #{providerRecordId}, #{keyword}, #{countryCode}, #{collectedAt}, #{licenseBasis},
                 #{idempotencyKey}, #{processingStatus}, CAST(#{payload} AS jsonb), #{createdAt})
            ON CONFLICT (task_id, provider_record_id) DO NOTHING
            """)
    int insertIgnore(@Param("id") long id,
                      @Param("ownerId") long ownerId,
                      @Param("taskId") long taskId,
                      @Param("searchId") Long searchId,
                      @Param("provider") String provider,
                      @Param("sourceType") String sourceType,
                      @Param("sourceUrl") String sourceUrl,
                      @Param("providerRecordId") String providerRecordId,
                      @Param("keyword") String keyword,
                      @Param("countryCode") String countryCode,
                      @Param("collectedAt") java.time.OffsetDateTime collectedAt,
                      @Param("licenseBasis") String licenseBasis,
                      @Param("idempotencyKey") String idempotencyKey,
                      @Param("processingStatus") String processingStatus,
                      @Param("payload") String payload,
                      @Param("createdAt") java.time.OffsetDateTime createdAt);


    @Select("""
            SELECT id, owner_id, task_id, search_id, result_id, provider, source_type,
                   source_url, provider_record_id, keyword, country_code, collected_at,
                   license_basis, idempotency_key, processing_status, company_id,
                   payload, created_at
              FROM raw_data
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    RawRecord findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);

    @Select("""
            SELECT id, owner_id, task_id, search_id, result_id, provider, source_type,
                   source_url, provider_record_id, keyword, country_code, collected_at,
                   license_basis, idempotency_key, processing_status, company_id,
                   payload, created_at
              FROM raw_data
             WHERE task_id = #{taskId}
             ORDER BY id
            """)
    List<RawRecord> findByTaskId(@Param("taskId") long taskId);

    @Select("""
            SELECT id, owner_id, task_id, search_id, result_id, provider, source_type,
                   source_url, provider_record_id, keyword, country_code, collected_at,
                   license_basis, idempotency_key, processing_status, company_id,
                   payload, created_at
              FROM raw_data
             WHERE owner_id = #{ownerId}
             ORDER BY collected_at DESC NULLS LAST, id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<RawRecord> findPageByOwner(@Param("ownerId") long ownerId,
                                    @Param("limit") int limit,
                                    @Param("offset") int offset);

    @Select("""
            SELECT COUNT(*) FROM raw_data
             WHERE owner_id = #{ownerId} AND task_id = #{taskId}
               AND processing_status = #{status}
            """)
    long countByTaskAndStatus(@Param("ownerId") long ownerId,
                              @Param("taskId") long taskId,
                              @Param("status") String status);

    /** J12：导入推进后回写 processing_status / company_id（原始记录保持可追溯）。 */
    @Update("""
            UPDATE raw_data
               SET processing_status = #{processingStatus}, company_id = #{companyId}
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateCompanyId(@Param("id") long id,
                        @Param("ownerId") long ownerId,
                        @Param("processingStatus") String processingStatus,
                        @Param("companyId") Long companyId);
}
