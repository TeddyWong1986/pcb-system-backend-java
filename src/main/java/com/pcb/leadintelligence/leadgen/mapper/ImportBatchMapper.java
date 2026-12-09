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
            SELECT id, owner_id, type, label, total, imported, created_at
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
            SELECT id, owner_id, type, label, total, imported, created_at
              FROM import_batches
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    ImportBatch findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);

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
