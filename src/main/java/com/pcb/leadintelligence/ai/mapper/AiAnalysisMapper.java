package com.pcb.leadintelligence.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.ai.domain.AiAnalysis;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * {@code ai_analyses} Mapper：结果写入与公司历史读取。
 *
 * <p>历史按公司分页，固定排序 {@code created_at DESC, id DESC}（同时刻的多条结果不会翻页重复）。
 */
@Mapper
public interface AiAnalysisMapper extends BaseMapper<AiAnalysis> {

    @Select("SELECT 'AI-' || LPAD(nextval('ai_analysis_ref_seq')::text, 5, '0')")
    String nextAnalysisRef();

    @Insert("""
            INSERT INTO ai_analyses
                (id, analysis_ref, owner_id, company_id, type, result, score, confidence,
                 suggested_grade, inputs, model, prompt_version, run_id, created_at)
            VALUES
                (#{id}, #{analysisRef}, #{ownerId}, #{companyId}, #{type},
                 CAST(#{result} AS JSONB), CAST(#{score} AS JSONB), #{confidence},
                 #{suggestedGrade}, CAST(#{inputs} AS JSONB), #{model}, #{promptVersion},
                 #{runId}, #{createdAt})
            """)
    int insertAnalysis(AiAnalysis analysis);

    @Select("""
            <script>
            SELECT * FROM ai_analyses
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
             <if test="type != null and type != ''"> AND type = #{type} </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AiAnalysis> pageByCompany(@Param("ownerId") Long ownerId,
                                   @Param("companyId") Long companyId,
                                   @Param("type") String type,
                                   @Param("limit") int limit,
                                   @Param("offset") int offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM ai_analyses
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
             <if test="type != null and type != ''"> AND type = #{type} </if>
            </script>
            """)
    long countByCompany(@Param("ownerId") Long ownerId,
                        @Param("companyId") Long companyId,
                        @Param("type") String type);

    /** 按对外引用读取；同时接受数字主键（旧链接可用）。 */
    @Select("""
            SELECT * FROM ai_analyses
             WHERE owner_id = #{ownerId}
               AND (analysis_ref = #{ref} OR id::text = #{ref})
             LIMIT 1
            """)
    AiAnalysis findByRef(@Param("ownerId") Long ownerId, @Param("ref") String ref);
}
