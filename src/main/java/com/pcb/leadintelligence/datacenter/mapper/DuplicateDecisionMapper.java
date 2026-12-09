package com.pcb.leadintelligence.datacenter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.datacenter.domain.DuplicateDecision;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 去重处置决策 Mapper（duplicate_decisions）。
 */
@Mapper
public interface DuplicateDecisionMapper extends BaseMapper<DuplicateDecision> {

    @Insert("""
            INSERT INTO duplicate_decisions
                (id, owner_id, case_id, action, at, by_user_id, note, fields, result)
            VALUES
                (#{id}, #{ownerId}, #{caseId}, #{action}, #{at}, #{byUserId}, #{note},
                 CAST(#{fields} AS JSONB), CAST(#{result} AS JSONB))
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("caseId") long caseId,
               @Param("action") String action,
               @Param("at") java.time.OffsetDateTime at,
               @Param("byUserId") Long byUserId,
               @Param("note") String note,
               @Param("fields") String fields,
               @Param("result") String result);

    /** 案件的全部处置决策（来源回溯：谁在何时以什么动作处置的）。 */
    @Select("""
            SELECT id, owner_id, case_id, action, at, by_user_id, note, fields, result
              FROM duplicate_decisions
             WHERE owner_id = #{ownerId} AND case_id = #{caseId}
             ORDER BY at DESC, id DESC
            """)
    List<DuplicateDecision> findByCase(@Param("ownerId") long ownerId, @Param("caseId") long caseId);
}
