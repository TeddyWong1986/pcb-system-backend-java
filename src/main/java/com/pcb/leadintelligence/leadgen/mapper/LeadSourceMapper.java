package com.pcb.leadintelligence.leadgen.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.leadgen.domain.LeadSource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 数据源配置持久化（API-07.01）。读写分离口径：读取永远走 {@link #findPageByOwner} /
 * {@link #findByOwnerAndId}（显式列），写入走实体更新（{@code updated_at} 由数据库
 * DEFAULT now() 兜底，乐观并发按配置行版本推进）。
 */
@Mapper
public interface LeadSourceMapper extends BaseMapper<LeadSource> {

    /**
     * 分页读取：只回 credential_hint，绝不回 credential_cipher（凭据不落响应）。
     *
     * <p>一条查询完成列表（数据源页与 Lead Generation 来源选择共用），不逐行回查。
     */
    String SELECT_COLUMNS = """
            s.id, s.owner_id, s.name, s.type, s.provider, s.license,
            s.credential_hint, s.rate_limit, s.scope, s.note, s.enabled,
            s.last_test_at, s.last_test_result, s.last_test_message,
            s.last_run_at, s.last_run_status,
            s.created_at, s.updated_at
            """;

    @Select("SELECT " + SELECT_COLUMNS + """
            FROM lead_sources s
           WHERE s.owner_id = #{ownerId}
           ORDER BY s.name
           LIMIT #{limit} OFFSET #{offset}
            """)
    List<LeadSource> findPageByOwner(@Param("ownerId") long ownerId,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM lead_sources WHERE owner_id = #{ownerId}")
    long countByOwner(@Param("ownerId") long ownerId);

    /** 全部来源（搜索创建时按启用过滤；来源数量小，一条查询）。 */
    @Select("SELECT " + SELECT_COLUMNS + """
            FROM lead_sources s
           WHERE s.owner_id = #{ownerId}
           ORDER BY s.name
            """)
    List<LeadSource> findAllByOwner(@Param("ownerId") long ownerId);

    @Select("SELECT " + SELECT_COLUMNS + """
            FROM lead_sources s
           WHERE s.owner_id = #{ownerId} AND s.id = #{id}
            """)
    LeadSource findByOwnerAndId(@Param("ownerId") long ownerId, @Param("id") long id);
}
