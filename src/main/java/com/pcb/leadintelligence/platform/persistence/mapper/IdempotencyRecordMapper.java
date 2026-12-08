package com.pcb.leadintelligence.platform.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.platform.persistence.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * {@code idempotency_records} Mapper：只负责 SQL，不承载业务规则。
 */
@Mapper
public interface IdempotencyRecordMapper extends BaseMapper<IdempotencyRecord> {

    /**
     * 结算幂等记录：置 COMPLETED 并落 JSONB 响应体。
     * response_body 必须显式 CAST 为 JSONB——实体更新路径不携带字段的 typeHandler。
     */
    @Update("UPDATE idempotency_records"
            + " SET status = 'COMPLETED', response_status = #{responseStatus},"
            + " response_body = CAST(#{responseBody} AS JSONB)"
            + " WHERE owner_id = #{ownerId} AND operation_id = #{operationId}"
            + " AND idempotency_key = #{idempotencyKey} AND status = 'IN_PROGRESS'")
    int complete(@Param("ownerId") long ownerId,
                 @Param("operationId") String operationId,
                 @Param("idempotencyKey") String idempotencyKey,
                 @Param("responseStatus") int responseStatus,
                 @Param("responseBody") String responseBody);
}
