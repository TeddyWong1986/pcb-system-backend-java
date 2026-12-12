package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.ImportBatch;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 导入批次持久化（J11，POST /imports 的落点）。批次是「一批原始记录推进 CRM」的账本：
 * {@code total} 受理时写入，{@code imported} 由单条导入累计回写，批次页因此能查回
 * 逐行结果（契约 §3 数据中心「结果能从批次页查回」）。
 */
@Mapper
public interface ImportBatchMapper extends BaseMapper<ImportBatch> {

    @Select("""
            SELECT id, owner_id, type, label, file_name, entity, source, license, delimiter,
                   total, imported, created, linked, review, skipped, failed, status,
                   rule_version, created_at, finished_at
              FROM import_batches
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<ImportBatch> findPageByOwner(@Param("ownerId") long ownerId,
                                      @Param("limit") int limit,
                                      @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM import_batches WHERE owner_id = #{ownerId}")
    long countByOwner(@Param("ownerId") long ownerId);

    @Select("""
            SELECT id, owner_id, type, label, file_name, entity, source, license, delimiter,
                   total, imported, created, linked, review, skipped, failed, status,
                   rule_version, created_at, finished_at
              FROM import_batches
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    ImportBatch findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 幂等重放判定（API-08.04 公司 CSV 导入）：按 (owner, key) 找回首次批次。 */
    @Select("""
            SELECT id, owner_id, type, label, file_name, entity, source, license, delimiter,
                   total, imported, created, linked, review, skipped, failed, status,
                   rule_version, created_at, finished_at
              FROM import_batches
             WHERE owner_id = #{ownerId} AND idempotency_key = #{key}
            """)
    ImportBatch findByIdempotencyKey(@Param("ownerId") long ownerId, @Param("key") String key);

    /** 公司 CSV 导入：落批次账本头（文件/来源/许可/幂等键与计数字段）。 */
    @Insert("""
            INSERT INTO import_batches
                (id, owner_id, type, label, file_name, total, imported, created, linked, review,
                 skipped, failed, status, rule_version, entity, source, license, delimiter,
                 encoding, by_user_id, idempotency_key, created_at)
            VALUES
                (#{id}, #{ownerId}, 'CSV', #{fileName}, #{fileName}, #{total}, 0, 0, 0, 0,
                 0, 0, 'PROCESSING', #{ruleVersion}, 'Companies', #{source}, #{license}, #{delimiter},
                 'UTF-8', #{byUserId}, #{idempotencyKey}, now())
            """)
    int insertCompanyImportBatch(@Param("id") long id,
                                 @Param("ownerId") long ownerId,
                                 @Param("fileName") String fileName,
                                 @Param("total") int total,
                                 @Param("ruleVersion") String ruleVersion,
                                 @Param("source") String source,
                                 @Param("license") String license,
                                 @Param("delimiter") String delimiter,
                                 @Param("byUserId") Long byUserId,
                                 @Param("idempotencyKey") String idempotencyKey);

    /** 公司 CSV 导入：批次汇总回写（逐行结果聚合 + 结束时间）。 */
    @Update("""
            UPDATE import_batches
               SET imported = #{imported}, created = #{created}, linked = #{linked},
                   review = #{review}, skipped = #{skipped}, failed = #{failed},
                   status = #{status}, finished_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int finishBatchStats(@Param("id") long id,
                         @Param("ownerId") long ownerId,
                         @Param("imported") int imported,
                         @Param("created") int created,
                         @Param("linked") int linked,
                         @Param("review") int review,
                         @Param("skipped") int skipped,
                         @Param("failed") int failed,
                         @Param("status") String status);

    /**
     * 搜索/采集结果入口（API-08.04）：单条导入后按结果累加批次计数。
     *
     * <p>受理时 {@code total} 已写入，累计到 {@code imported >= total} 即视为该批次完成，
     * 因此搜索入口的批次在导入历史页也能看到 created/linked 与状态，而不是只有 imported。
     */
    @Update("""
            UPDATE import_batches
               SET imported = imported + 1,
                   created = created + CASE WHEN #{outcome} = 'CREATED' THEN 1 ELSE 0 END,
                   linked = linked + CASE WHEN #{outcome} = 'LINKED' THEN 1 ELSE 0 END,
                   status = CASE WHEN total > 0 AND imported + 1 >= total THEN 'COMPLETED' ELSE status END,
                   finished_at = CASE WHEN total > 0 AND imported + 1 >= total THEN now() ELSE finished_at END
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int incrementOutcome(@Param("id") long id,
                         @Param("ownerId") long ownerId,
                         @Param("outcome") String outcome);

    /** 批次下一条行号（首行从 2 起：表头占第 1 行）。 */
    @Select("SELECT COALESCE(MAX(row_no), 1) + 1 FROM import_batch_rows WHERE owner_id = #{ownerId} AND batch_id = #{batchId}")
    int nextRowNo(@Param("ownerId") long ownerId, @Param("batchId") long batchId);

    /** J12：落批次账本头（全字段）。 */
    @Insert("""
            INSERT INTO import_batches
                (id, owner_id, type, label, total, imported, created, linked, review,
                 skipped, failed, status, rule_version, created_at)
            VALUES
                (#{id}, #{ownerId}, #{type}, #{label}, #{total}, #{imported}, #{created}, #{linked},
                 #{review}, #{skipped}, #{failed}, #{status}, #{ruleVersion}, #{createdAt})
            """)
    int insertFull(@Param("id") long id,
                   @Param("ownerId") long ownerId,
                   @Param("type") String type,
                   @Param("label") String label,
                   @Param("total") int total,
                   @Param("imported") int imported,
                   @Param("created") int created,
                   @Param("linked") int linked,
                   @Param("review") int review,
                   @Param("skipped") int skipped,
                   @Param("failed") int failed,
                   @Param("status") String status,
                   @Param("ruleVersion") String ruleVersion,
                   @Param("createdAt") java.time.OffsetDateTime createdAt);

    /** J12：批次汇总回写（行级账本聚合后）。 */
    @Update("""
            UPDATE import_batches
               SET imported = #{imported}, created = #{created}, linked = #{linked},
                   review = #{review}, skipped = #{skipped}, failed = #{failed}, status = #{status}
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateStats(@Param("id") long id,
                    @Param("ownerId") long ownerId,
                    @Param("imported") int imported,
                    @Param("created") int created,
                    @Param("linked") int linked,
                    @Param("review") int review,
                    @Param("skipped") int skipped,
                    @Param("failed") int failed,
                    @Param("status") String status);
}
