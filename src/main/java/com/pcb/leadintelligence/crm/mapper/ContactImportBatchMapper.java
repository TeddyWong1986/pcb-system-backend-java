package com.pcb.leadintelligence.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.crm.domain.ContactImportBatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * {@code contact_import_batches} Mapper：只写 SQL。
 *
 * <p>批次行是「这一批到底导入了什么」的持久证据；幂等重放不新建批次，
 * 因此同一个 Idempotency-Key 最多对应一条批次记录。
 */
@Mapper
public interface ContactImportBatchMapper extends BaseMapper<ContactImportBatch> {

    /** Owner 范围内按时间倒序的导入批次（审计/回溯用）。 */
    @Select("SELECT * FROM contact_import_batches WHERE owner_id = #{ownerId}" +
            " ORDER BY created_at DESC, id DESC LIMIT #{limit}")
    List<ContactImportBatch> findRecent(@Param("ownerId") Long ownerId, @Param("limit") int limit);

    /** 幂等键对应的批次（同键同体重放时校验批次唯一性）。 */
    @Select("SELECT * FROM contact_import_batches WHERE owner_id = #{ownerId}" +
            " AND idempotency_key = #{idempotencyKey} ORDER BY created_at DESC LIMIT 1")
    ContactImportBatch findByIdempotencyKey(@Param("ownerId") Long ownerId,
                                            @Param("idempotencyKey") String idempotencyKey);
}
