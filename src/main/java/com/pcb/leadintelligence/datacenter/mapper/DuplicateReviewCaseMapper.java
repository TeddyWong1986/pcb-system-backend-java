package com.pcb.leadintelligence.datacenter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.datacenter.domain.DuplicateReviewCase;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 人工去重复核 Mapper（duplicate_review_cases）。
 *
 * <p>扫描创建用 {@link #insertCase}；列表按 owner 限定 + 状态/类型筛选 + 关键词。
 */
@Mapper
public interface DuplicateReviewCaseMapper extends BaseMapper<DuplicateReviewCase> {

    @Insert("""
            INSERT INTO duplicate_review_cases
                (id, owner_id, type, status, score, confidence, evidence, a, b,
                 a_company_id, b_raw_id, b_company_id, created_at)
            VALUES
                (#{id}, #{ownerId}, #{type}, #{status}, #{score}, #{confidence},
                 CAST(#{evidence} AS JSONB), CAST(#{a} AS JSONB), CAST(#{b} AS JSONB),
                 #{aCompanyId}, #{bRawId}, #{bCompanyId}, #{createdAt})
            """)
    int insertCase(@Param("id") long id,
                   @Param("ownerId") long ownerId,
                   @Param("type") String type,
                   @Param("status") String status,
                   @Param("score") int score,
                   @Param("confidence") String confidence,
                   @Param("evidence") String evidence,
                   @Param("a") String a,
                   @Param("b") String b,
                   @Param("aCompanyId") Long aCompanyId,
                   @Param("bRawId") Long bRawId,
                   @Param("bCompanyId") Long bCompanyId,
                   @Param("createdAt") java.time.OffsetDateTime createdAt);

    @Select("""
            SELECT id, owner_id, type, status, score, confidence, evidence, a, b,
                   a_company_id, b_raw_id, b_company_id, created_at
              FROM duplicate_review_cases
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<DuplicateReviewCase> findPageByOwner(@Param("ownerId") long ownerId,
                                               @Param("limit") int limit,
                                               @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM duplicate_review_cases WHERE owner_id = #{ownerId}")
    long countByOwner(@Param("ownerId") long ownerId);

    @Select("""
            SELECT id, owner_id, type, status, score, confidence, evidence, a, b,
                   a_company_id, b_raw_id, b_company_id, created_at
              FROM duplicate_review_cases
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    DuplicateReviewCase findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 人工处置后更新案件状态（OPEN → RESOLVED / CLOSED）。 */
    @Update("""
            UPDATE duplicate_review_cases
               SET status = #{status}
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateStatus(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("status") String status);
}
