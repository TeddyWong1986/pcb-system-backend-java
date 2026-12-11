package com.pcb.leadintelligence.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.ai.domain.AiDraft;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * {@code ai_drafts} Mapper：草稿写入与按公司读取（J21 API-15.03）。
 */
@Mapper
public interface AiDraftMapper extends BaseMapper<AiDraft> {

    @Select("SELECT 'GEN-' || LPAD(nextval('ai_draft_ref_seq')::text, 4, '0')")
    String nextDraftRef();

    @Insert("""
            INSERT INTO ai_drafts
                (id, draft_ref, owner_id, company_id, contact_id, email_type, tone, subject, body,
                 chinese_explanation, evidence, warnings, model, run_id, created_at)
            VALUES
                (#{id}, #{draftRef}, #{ownerId}, #{companyId}, #{contactId}, #{emailType}, #{tone},
                 #{subject}, #{body}, #{chineseExplanation},
                 CAST(#{evidence} AS JSONB), CAST(#{warnings} AS JSONB),
                 #{model}, #{runId}, #{createdAt})
            """)
    int insertDraft(AiDraft draft);

    @Select("""
            <script>
            SELECT * FROM ai_drafts
             WHERE owner_id = #{ownerId}
             <if test="companyId != null"> AND company_id = #{companyId} </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AiDraft> page(@Param("ownerId") Long ownerId,
                       @Param("companyId") Long companyId,
                       @Param("limit") int limit,
                       @Param("offset") int offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM ai_drafts
             WHERE owner_id = #{ownerId}
             <if test="companyId != null"> AND company_id = #{companyId} </if>
            </script>
            """)
    long count(@Param("ownerId") Long ownerId, @Param("companyId") Long companyId);
}
