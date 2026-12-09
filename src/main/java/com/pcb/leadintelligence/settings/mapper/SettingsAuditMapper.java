package com.pcb.leadintelligence.settings.mapper;

import com.pcb.leadintelligence.crm.domain.AuditEvent;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 设置审计 Mapper：写共享的 {@code audit_events} 表（entity_type='settings'）。
 *
 * <p>设置模块自建 mapper 而不是依赖 crm 的 {@code AuditEventMapper}：JAVA-DEVELOPMENT-INSTRUCTIONS
 * 要求模块之间只通过 service 接口协作，审计表是共享基础设施，SQL 各自持有更内聚。
 * {@code before_data}/{@code after_data} 只记 area/changed/keyVersion——**永不记密文**
 * （SECURITY.md「审计关键操作」）。
 */
@Mapper
public interface SettingsAuditMapper {

    @Insert("INSERT INTO audit_events (id, owner_id, entity_type, entity_id, action, actor_id," +
            "                 request_id, before_data, after_data, occurred_at) " +
            "VALUES (#{id}, #{ownerId}, 'settings', 0, #{action}, #{actorId}," +
            "         #{requestId}, CAST(#{beforeData} AS JSONB), CAST(#{afterData} AS JSONB), #{occurredAt})")
    int insert(@Param("id") Long id,
               @Param("ownerId") Long ownerId,
               @Param("action") String action,
               @Param("actorId") Long actorId,
               @Param("requestId") String requestId,
               @Param("beforeData") String beforeData,
               @Param("afterData") String afterData,
               @Param("occurredAt") Instant occurredAt);

    /** 设置历史（最近 N 条，仅元数据——before/after 里的凭据内容不返回给 UI）。 */
    @Select("SELECT id, owner_id, entity_type, entity_id, action, actor_id, request_id," +
            "        before_data, after_data, occurred_at" +
            " FROM audit_events" +
            " WHERE owner_id = #{ownerId} AND entity_type = 'settings'" +
            " ORDER BY occurred_at DESC LIMIT #{limit}")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "entity_type", property = "entityType"),
            @Result(column = "entity_id", property = "entityId"),
            @Result(column = "action", property = "action"),
            @Result(column = "actor_id", property = "actorId"),
            @Result(column = "request_id", property = "requestId"),
            @Result(column = "before_data", property = "beforeData",
                    typeHandler = JacksonTypeHandler.class),
            @Result(column = "after_data", property = "afterData",
                    typeHandler = JacksonTypeHandler.class),
            @Result(column = "occurred_at", property = "occurredAt")
    })
    List<AuditEvent> recentSettings(@Param("ownerId") Long ownerId, @Param("limit") int limit);
}
