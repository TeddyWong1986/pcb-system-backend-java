package com.pcb.leadintelligence.datacenter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.datacenter.domain.NormalizedVersion;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 标准化版本账本 Mapper（normalized_versions）。
 *
 * <p>写入用 {@link #insertVersion}（版本号由服务层按 raw_id 递增计算，唯一键兜底并发），
 * 读取带 {@code owner_id} 限定：详情取最新版本，列表按 raw_id 聚合。
 */
@Mapper
public interface NormalizedVersionMapper extends BaseMapper<NormalizedVersion> {

    @Insert("""
            INSERT INTO normalized_versions
                (id, owner_id, raw_id, version, status, fields, issues, changes, overrides,
                 manual, rules, rule_version, created_at, updated_at)
            VALUES
                (#{id}, #{ownerId}, #{rawId}, #{version}, #{status}, CAST(#{fields} AS JSONB),
                 CAST(#{issues} AS JSONB), CAST(#{changes} AS JSONB), CAST(#{overrides} AS JSONB),
                 CAST(#{manual} AS JSONB), CAST(#{rules} AS JSONB), #{ruleVersion}, #{createdAt}, #{updatedAt})
            """)
    int insertVersion(@Param("id") long id,
                      @Param("ownerId") long ownerId,
                      @Param("rawId") long rawId,
                      @Param("version") int version,
                      @Param("status") String status,
                      @Param("fields") String fields,
                      @Param("issues") String issues,
                      @Param("changes") String changes,
                      @Param("overrides") String overrides,
                      @Param("manual") String manual,
                      @Param("rules") String rules,
                      @Param("ruleVersion") String ruleVersion,
                      @Param("createdAt") java.time.OffsetDateTime createdAt,
                      @Param("updatedAt") java.time.OffsetDateTime updatedAt);

    /** 最新版本（列表/详情用）。 */
    @Select("""
            SELECT * FROM normalized_versions
             WHERE owner_id = #{ownerId} AND raw_id = #{rawId}
             ORDER BY version DESC
             LIMIT 1
            """)
    NormalizedVersion findLatest(@Param("ownerId") long ownerId, @Param("rawId") long rawId);

    /** 下一版本号（人工更正写新版本前取）。 */
    @Select("""
            SELECT COALESCE(MAX(version), 0) + 1
              FROM normalized_versions
             WHERE owner_id = #{ownerId} AND raw_id = #{rawId}
            """)
    int nextVersion(@Param("ownerId") long ownerId, @Param("rawId") long rawId);

    /** 该 owner 全部最新版本（标准化列表页用，raw_id 维度一行一记录）。 */
    @Select("""
            SELECT DISTINCT ON (raw_id) *
              FROM normalized_versions
             WHERE owner_id = #{ownerId}
             ORDER BY raw_id, version DESC
            """)
    List<NormalizedVersion> findLatestPage(@Param("ownerId") long ownerId);

    /** 全部版本历史（详情页 history：人工更正的每一次追加）。 */
    @Select("""
            SELECT * FROM normalized_versions
             WHERE owner_id = #{ownerId} AND raw_id = #{rawId}
             ORDER BY version
            """)
    List<NormalizedVersion> findHistory(@Param("ownerId") long ownerId, @Param("rawId") long rawId);
}
