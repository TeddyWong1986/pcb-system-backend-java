package com.pcb.leadintelligence.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.ai.domain.AiRun;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code ai_runs} Mapper：运行台账的写入、配额计数与分页。
 *
 * <p>配额口径与「runsToday」共用 {@link #countToday}：按 Owner 时区的**本地零点**切分，
 * 与 Dashboard/跟进的时间边界保持一致（{@code API-CONTRACT.md} §1「时刻」）。
 */
@Mapper
public interface AiRunMapper extends BaseMapper<AiRun> {

    /** 全局递增的对外引用（RUN-00001）；对外不暴露 bigint 主键。 */
    @Select("SELECT 'RUN-' || LPAD(nextval('ai_run_ref_seq')::text, 5, '0')")
    String nextRunRef();

    @Insert("""
            INSERT INTO ai_runs
                (id, run_ref, owner_id, request_id, type, status, company_id, company_name,
                 model, prompt_version, shared_fields, started_at)
            VALUES
                (#{run.id}, #{run.runRef}, #{run.ownerId}, #{run.requestId}, #{run.type}, #{run.status},
                 #{run.companyId}, #{run.companyName}, #{run.model}, #{run.promptVersion},
                 CAST(#{run.sharedFields} AS JSONB), #{run.startedAt})
            """)
    int insertRun(@Param("run") AiRun run);

    @Update("""
            UPDATE ai_runs
               SET status = 'COMPLETED', result_summary = #{summary},
                   result_payload = CAST(#{payload} AS JSONB),
                   finished_at = #{finishedAt}, duration_ms = #{durationMs}
             WHERE id = #{id}
            """)
    int completeRun(@Param("id") Long id,
                    @Param("summary") String summary,
                    @Param("payload") String payload,
                    @Param("finishedAt") OffsetDateTime finishedAt,
                    @Param("durationMs") long durationMs);

    @Update("""
            UPDATE ai_runs
               SET status = 'FAILED', error_key = #{errorKey}, error_message = #{errorMessage},
                   finished_at = #{finishedAt}, duration_ms = #{durationMs}
             WHERE id = #{id}
            """)
    int failRun(@Param("id") Long id,
                @Param("errorKey") String errorKey,
                @Param("errorMessage") String errorMessage,
                @Param("finishedAt") OffsetDateTime finishedAt,
                @Param("durationMs") long durationMs);

    /** 本地零点起的运行次数（含失败：额度按「尝试」而非「成功」计数）。 */
    @Select("""
            SELECT COUNT(*) FROM ai_runs
             WHERE owner_id = #{ownerId}
               AND started_at >= (date_trunc('day', now() AT TIME ZONE #{timeZone}) AT TIME ZONE #{timeZone})
            """)
    long countToday(@Param("ownerId") Long ownerId, @Param("timeZone") String timeZone);

    @Select("""
            <script>
            SELECT * FROM ai_runs
             WHERE owner_id = #{ownerId}
             <if test="type != null and type != ''"> AND type = #{type} </if>
             <if test="companyId != null"> AND company_id = #{companyId} </if>
             ORDER BY started_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AiRun> page(@Param("ownerId") Long ownerId,
                     @Param("type") String type,
                     @Param("companyId") Long companyId,
                     @Param("limit") int limit,
                     @Param("offset") int offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM ai_runs
             WHERE owner_id = #{ownerId}
             <if test="type != null and type != ''"> AND type = #{type} </if>
             <if test="companyId != null"> AND company_id = #{companyId} </if>
            </script>
            """)
    long count(@Param("ownerId") Long ownerId,
               @Param("type") String type,
               @Param("companyId") Long companyId);
}
