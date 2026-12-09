package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.Search;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 搜索父任务持久化（API-07.02）。
 *
 * <p>幂等键在 Owner 范围内唯一（{@code uk_searches_owner_idem}）：{@link #findByIdempotency}
 * 只查不建——重放直接命中已有搜索，不产生第二条搜索，也不重跑采集。
 */
@Mapper
public interface SearchMapper extends BaseMapper<Search> {

    String SELECT_COLUMNS = """
            id, owner_id, keyword, country_code, region, industry, product, company_type,
            result_limit, filters, sources, status, result_count, idempotency_key,
            created_at, updated_at
            """;

    @Select("SELECT " + SELECT_COLUMNS + """
            FROM searches
           WHERE owner_id = #{ownerId}
           ORDER BY created_at DESC, id DESC
           LIMIT #{limit} OFFSET #{offset}
            """)
    List<Search> findPageByOwner(@Param("ownerId") long ownerId,
                                 @Param("limit") int limit,
                                 @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM searches WHERE owner_id = #{ownerId}")
    long countByOwner(@Param("ownerId") long ownerId);

    @Select("SELECT " + SELECT_COLUMNS + """
            FROM searches
           WHERE owner_id = #{ownerId} AND idempotency_key = #{idempotencyKey}
            """)
    Search findByIdempotency(@Param("ownerId") long ownerId,
                             @Param("idempotencyKey") String idempotencyKey);

    @Select("SELECT " + SELECT_COLUMNS + """
            FROM searches
           WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    Search findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);
}
