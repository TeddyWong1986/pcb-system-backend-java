package com.pcb.leadintelligence.backup.mapper;

import com.pcb.leadintelligence.backup.domain.BackupJob;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 备份作业 Mapper（{@code backup_jobs}，V17）。
 *
 * <p>并发判定是实例级的（一个 PostgreSQL 同一时刻只跑一个 pg_dump）：
 * {@link #findRunning()} 不带 owner 条件；历史与 lastSuccessful 按 Owner 过滤。
 */
@Mapper
public interface BackupJobMapper {

    @Insert("INSERT INTO backup_jobs (id, owner_id, type, status, started_at, retention_days," +
            "                 created_by, lease_owner, lease_expires_at, note)" +
            "VALUES (#{id}, #{ownerId}, #{type}, 'RUNNING', #{startedAt}, #{retentionDays}," +
            "         #{createdBy}, #{leaseOwner}, #{leaseExpiresAt}, #{note})")
    int insert(BackupJob job);

    @Select("SELECT id, owner_id, type, status, started_at, finished_at, size_bytes, checksum," +
            "        error, note, retention_days, created_by, lease_owner, lease_expires_at" +
            " FROM backup_jobs WHERE id = #{id}")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "type", property = "type"),
            @Result(column = "status", property = "status"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "size_bytes", property = "sizeBytes"),
            @Result(column = "checksum", property = "checksum"),
            @Result(column = "error", property = "error"),
            @Result(column = "note", property = "note"),
            @Result(column = "retention_days", property = "retentionDays"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "lease_owner", property = "leaseOwner"),
            @Result(column = "lease_expires_at", property = "leaseExpiresAt")
    })
    BackupJob findById(@Param("id") Long id);

    /** 实例级并发判定：任意 Owner 的 RUNNING 作业（租约未过期者由 service 层区分）。 */
    @Select("SELECT id, owner_id, type, status, started_at, finished_at, size_bytes, checksum," +
            "        error, note, retention_days, created_by, lease_owner, lease_expires_at" +
            " FROM backup_jobs WHERE status = 'RUNNING' ORDER BY started_at LIMIT 1")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "type", property = "type"),
            @Result(column = "status", property = "status"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "size_bytes", property = "sizeBytes"),
            @Result(column = "checksum", property = "checksum"),
            @Result(column = "error", property = "error"),
            @Result(column = "note", property = "note"),
            @Result(column = "retention_days", property = "retentionDays"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "lease_owner", property = "leaseOwner"),
            @Result(column = "lease_expires_at", property = "leaseExpiresAt")
    })
    BackupJob findRunning();

    /** 租约接管：仅当仍是 RUNNING 时更新（防两个崩溃恢复者互相覆盖）。 */
    @Update("UPDATE backup_jobs SET lease_owner = #{leaseOwner}, lease_expires_at = #{leaseExpiresAt}" +
            " WHERE id = #{id} AND status = 'RUNNING'")
    int takeoverLease(@Param("id") Long id,
                      @Param("leaseOwner") String leaseOwner,
                      @Param("leaseExpiresAt") Instant leaseExpiresAt);

    @Update("UPDATE backup_jobs SET status = 'COMPLETED', finished_at = #{finishedAt}, size_bytes = #{sizeBytes}," +
            "        checksum = #{checksum}, lease_owner = NULL, lease_expires_at = NULL" +
            " WHERE id = #{id} AND status = 'RUNNING'")
    int completeSuccess(@Param("id") Long id,
                        @Param("finishedAt") Instant finishedAt,
                        @Param("sizeBytes") Long sizeBytes,
                        @Param("checksum") String checksum);

    @Update("UPDATE backup_jobs SET status = 'FAILED', finished_at = #{finishedAt}, error = #{error}," +
            "        lease_owner = NULL, lease_expires_at = NULL" +
            " WHERE id = #{id} AND status = 'RUNNING'")
    int completeFailure(@Param("id") Long id,
                        @Param("finishedAt") Instant finishedAt,
                        @Param("error") String error);

    /** Owner 历史（新→旧，最近 N 条）。 */
    @Select("SELECT id, owner_id, type, status, started_at, finished_at, size_bytes, checksum," +
            "        error, note, retention_days, created_by, lease_owner, lease_expires_at" +
            " FROM backup_jobs WHERE owner_id = #{ownerId} ORDER BY started_at DESC LIMIT #{limit}")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "type", property = "type"),
            @Result(column = "status", property = "status"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "size_bytes", property = "sizeBytes"),
            @Result(column = "checksum", property = "checksum"),
            @Result(column = "error", property = "error"),
            @Result(column = "note", property = "note"),
            @Result(column = "retention_days", property = "retentionDays"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "lease_owner", property = "leaseOwner"),
            @Result(column = "lease_expires_at", property = "leaseExpiresAt")
    })
    List<BackupJob> recentByOwner(@Param("ownerId") Long ownerId, @Param("limit") int limit);

    /** 该 Owner 最近一次成功备份的 started_at（无则 null）。 */
    @Select("SELECT started_at FROM backup_jobs" +
            " WHERE owner_id = #{ownerId} AND status = 'COMPLETED'" +
            " ORDER BY started_at DESC LIMIT 1")
    Instant lastSuccessfulAt(@Param("ownerId") Long ownerId);

    /** 保留清理：返回被清理的作业 id（文件名由 id 推导，service 层删文件）。 */
    @Select("SELECT id FROM backup_jobs" +
            " WHERE status IN ('COMPLETED', 'FAILED') AND started_at < now() - make_interval(days => #{retentionDays})" +
            " ORDER BY started_at")
    List<Long> expiredJobIds(@Param("retentionDays") int retentionDays);

    @Update("DELETE FROM backup_jobs WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
