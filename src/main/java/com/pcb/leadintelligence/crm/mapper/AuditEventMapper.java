package com.pcb.leadintelligence.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.crm.domain.AuditEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 审计事件 Mapper：只写 SQL。
 *
 * <p>{@code before_data}/{@code after_data} 以 JSON 文本写入（CAST AS JSONB），
 * 读取时由 {@link AuditEvent} 的 JacksonTypeHandler 反序列化。
 */
@Mapper
public interface AuditEventMapper extends BaseMapper<AuditEvent> {

    @Insert("INSERT INTO audit_events (id, owner_id, entity_type, entity_id, action, actor_id," +
            "                 request_id, before_data, after_data, occurred_at) " +
            "VALUES (#{id}, #{ownerId}, #{entityType}, #{entityId}, #{action}, #{actorId}," +
            "         #{requestId}, CAST(#{beforeData} AS JSONB), CAST(#{afterData} AS JSONB), #{occurredAt})")
    int insert(@Param("id") Long id,
               @Param("ownerId") Long ownerId,
               @Param("entityType") String entityType,
               @Param("entityId") Long entityId,
               @Param("action") String action,
               @Param("actorId") Long actorId,
               @Param("requestId") String requestId,
               @Param("beforeData") String beforeData,
               @Param("afterData") String afterData,
               @Param("occurredAt") java.time.Instant occurredAt);

    /** 时间线用：某公司（owner 限定）的审计事件，时间降序。 */
    @Select("SELECT * FROM audit_events" +
            " WHERE owner_id = #{ownerId} AND entity_type = #{entityType} AND entity_id = #{entityId}" +
            " ORDER BY occurred_at DESC, id DESC")
    List<AuditEvent> findForEntity(@Param("ownerId") Long ownerId,
                                   @Param("entityType") String entityType,
                                   @Param("entityId") Long entityId);
}
