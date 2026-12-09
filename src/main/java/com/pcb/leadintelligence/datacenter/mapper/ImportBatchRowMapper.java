package com.pcb.leadintelligence.datacenter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.datacenter.domain.ImportBatchRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 导入批次行级账本 Mapper（import_batch_rows）。
 *
 * <p>逐行写入；批次详情按行号查回（结果能从批次页查回）。
 */
@Mapper
public interface ImportBatchRowMapper extends BaseMapper<ImportBatchRow> {

    @Insert("""
            INSERT INTO import_batch_rows
                (id, owner_id, batch_id, row_no, raw_id, label, outcome, message,
                 company_id, case_id, values, created_at)
            VALUES
                (#{id}, #{ownerId}, #{batchId}, #{rowNo}, #{rawId}, #{label}, #{outcome},
                 #{message}, #{companyId}, #{caseId}, CAST(#{values} AS JSONB), #{createdAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("batchId") long batchId,
               @Param("rowNo") int rowNo,
               @Param("rawId") Long rawId,
               @Param("label") String label,
               @Param("outcome") String outcome,
               @Param("message") String message,
               @Param("companyId") Long companyId,
               @Param("caseId") Long caseId,
               @Param("values") String values,
               @Param("createdAt") java.time.OffsetDateTime createdAt);

    @Select("""
            SELECT id, owner_id, batch_id, row_no, raw_id, label, outcome, message,
                   company_id, case_id, values, created_at
              FROM import_batch_rows
             WHERE owner_id = #{ownerId} AND batch_id = #{batchId}
             ORDER BY row_no
            """)
    List<ImportBatchRow> findByBatch(@Param("ownerId") long ownerId, @Param("batchId") long batchId);

    /** 批次行计数（批次状态推导：created/linked/review/skipped/failed）。 */
    @Select("""
            SELECT outcome, COUNT(*) AS n
              FROM import_batch_rows
             WHERE owner_id = #{ownerId} AND batch_id = #{batchId}
             GROUP BY outcome
            """)
    List<OutcomeCount> countOutcomesByBatch(@Param("ownerId") long ownerId, @Param("batchId") long batchId);

    /** 全部批次行统计（导入历史页 stats）。 */
    @Select("""
            SELECT outcome, COUNT(*) AS n
              FROM import_batch_rows
             WHERE owner_id = #{ownerId}
             GROUP BY outcome
            """)
    List<OutcomeCount> countOutcomesByOwner(@Param("ownerId") long ownerId);

    /** 按 outcome 计数的小投影。 */
    record OutcomeCount(String outcome, long n) {
    }
}
