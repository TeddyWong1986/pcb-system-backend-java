package com.pcb.leadintelligence.backup.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

/**
 * 备份审计 Mapper：写共享的 {@code audit_events} 表（entity_type='backup'）。
 *
 * <p>after_data 只记 jobId/type/status/sizeBytes/checksum——**永不记文件路径中的
 * 凭据或命令行口令**（SECURITY.md「审计关键操作」：备份恢复必须可审计）。
 */
@Mapper
public interface BackupAuditMapper {

    @Insert("INSERT INTO audit_events (id, owner_id, entity_type, entity_id, action, actor_id," +
            "                 request_id, before_data, after_data, occurred_at) " +
            "VALUES (#{id}, #{ownerId}, 'backup', #{entityId}, #{action}, #{actorId}," +
            "         #{requestId}, CAST(#{beforeData} AS JSONB), CAST(#{afterData} AS JSONB), #{occurredAt})")
    int insert(@Param("id") Long id,
               @Param("ownerId") Long ownerId,
               @Param("entityId") long entityId,
               @Param("action") String action,
               @Param("actorId") Long actorId,
               @Param("requestId") String requestId,
               @Param("beforeData") String beforeData,
               @Param("afterData") String afterData,
               @Param("occurredAt") Instant occurredAt);
}
