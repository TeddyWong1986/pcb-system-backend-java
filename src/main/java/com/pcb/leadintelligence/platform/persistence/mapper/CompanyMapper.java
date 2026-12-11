package com.pcb.leadintelligence.platform.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * {@code companies} Mapper：只负责 SQL，不承载业务规则。
 *
 * <p>J06 起提供列表/详情/统计查询：动态 WHERE（筛选条件）+ 白名单映射后的 ORDER BY
 * + LIMIT/OFFSET；联系人聚合（contacts）以内联子查询按页批量计算，
 * 不按行发查询（API-CONTRACT §4.2 查询预算：列表请求最多 4 条业务 SELECT）。
 */
@Mapper
public interface CompanyMapper extends BaseMapper<Company> {

    /**
     * 分页查询公司行（含联系人聚合列）。
     *
     * @param state {@code active}/{@code archived}/null（null=不过滤 state）
     * @param orderBy 已由服务层按白名单映射好的 ORDER BY 片段（{@code ORDER BY ...}）
     */
    @Select("<script>" +
            "SELECT c.*, " +
            "  (SELECT COUNT(*) FROM contacts ct" +
            "     WHERE ct.company_id = c.id AND ct.owner_id = c.owner_id AND ct.archived_at IS NULL) AS contact_count, " +
            "  (SELECT MAX(ct.updated_at) FROM contacts ct" +
            "     WHERE ct.company_id = c.id AND ct.owner_id = c.owner_id AND ct.archived_at IS NULL) AS last_contact_at " +
            "FROM companies c " +
            "<where>" +
            "  <if test='ownerId != null'> AND c.owner_id = #{ownerId} </if>" +
            "  <if test='state != null'> AND c.state = #{state} </if>" +
            "  <if test='keyword != null'> AND (c.company_name ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR c.domain ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR c.email ILIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "  <if test='country != null'> AND c.country_code = #{country} </if>" +
            "  <if test='industry != null'> AND c.industry = #{industry} </if>" +
            "  <if test='companyType != null'> AND c.company_type = #{companyType} </if>" +
            "  <if test='grade != null'> AND c.lead_grade = #{grade} </if>" +
            "  <if test='status != null'> AND c.lead_status = #{status} </if>" +
            "  <if test='source != null'> AND c.source = #{source} </if>" +
            "  <if test='id != null'> AND c.id = #{id} </if>" +
            "</where>" +
            " ${orderBy}" +
            " LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<Company> pageRows(@Param("ownerId") Long ownerId,
                           @Param("state") String state,
                           @Param("keyword") String keyword,
                           @Param("country") String country,
                           @Param("industry") String industry,
                           @Param("companyType") String companyType,
                           @Param("grade") String grade,
                           @Param("status") String status,
                           @Param("source") String source,
                           @Param("id") Long id,
                           @Param("orderBy") String orderBy,
                           @Param("limit") int limit,
                           @Param("offset") int offset);

    /**
     * 统计：当前筛选条件下（未归档口径由调用方决定 state 过滤）的
     * total 与 A–D/unknown 计数，一条聚合查询完成（与分页无关）。
     */
    @Select("<script>" +
            "SELECT COUNT(*) AS total, " +
            "  COUNT(*) FILTER (WHERE c.lead_grade = 'A') AS a, " +
            "  COUNT(*) FILTER (WHERE c.lead_grade = 'B') AS b, " +
            "  COUNT(*) FILTER (WHERE c.lead_grade = 'C') AS c, " +
            "  COUNT(*) FILTER (WHERE c.lead_grade = 'D') AS d, " +
            "  COUNT(*) FILTER (WHERE c.lead_grade IS NULL OR c.lead_grade NOT IN ('A','B','C','D')) AS unknown " +
            "FROM companies c " +
            "<where>" +
            "  <if test='ownerId != null'> AND c.owner_id = #{ownerId} </if>" +
            "  <if test='state != null'> AND c.state = #{state} </if>" +
            "  <if test='keyword != null'> AND (c.company_name ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR c.domain ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR c.email ILIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "  <if test='country != null'> AND c.country_code = #{country} </if>" +
            "  <if test='industry != null'> AND c.industry = #{industry} </if>" +
            "  <if test='companyType != null'> AND c.company_type = #{companyType} </if>" +
            "  <if test='grade != null'> AND c.lead_grade = #{grade} </if>" +
            "  <if test='status != null'> AND c.lead_status = #{status} </if>" +
            "  <if test='source != null'> AND c.source = #{source} </if>" +
            "</where>" +
            "</script>")
    CompanyGradeAggregate aggregateStats(@Param("ownerId") Long ownerId,
                                         @Param("state") String state,
                                         @Param("keyword") String keyword,
                                         @Param("country") String country,
                                         @Param("industry") String industry,
                                         @Param("companyType") String companyType,
                                         @Param("grade") String grade,
                                         @Param("status") String status,
                                         @Param("source") String source);

    /** 归档公司总数（不受筛选影响，契约 §4.2 冻结口径）。 */
    @Select("SELECT COUNT(*) FROM companies WHERE owner_id = #{ownerId} AND state = 'archived'")
    long countArchived(@Param("ownerId") Long ownerId);

    /**
     * 写入 AI 评分（J21）：只更新分数，不动等级——等级只能由 {@code apply-grade} 人工确认后写入。
     *
     * <p>不带版本条件：评分是派生值，不是用户编辑。并发编辑公司时不应因为「刚跑了一次 AI」
     * 而让用户的保存失败；反过来，评分结果也不会覆盖用户正在编辑的字段。
     */
    @Update("UPDATE companies SET lead_score = #{score}, updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId}")
    int updateLeadScore(@Param("id") Long id, @Param("ownerId") Long ownerId, @Param("score") int score);

    /** 人工应用 AI 建议等级（J21）：同时落等级与当次分数，并递增版本号。 */
    @Update("UPDATE companies SET lead_grade = #{grade}, lead_score = #{score}, version = version + 1," +
            " updated_at = now() WHERE id = #{id} AND owner_id = #{ownerId}")
    int updateLeadGrade(@Param("id") Long id, @Param("ownerId") Long ownerId,
                        @Param("grade") String grade, @Param("score") int score);

    /**
     * 乐观锁更新（部分列）。返回受影响行数：0 = 版本冲突或不存在（调用方再区分）。
     *
     * @param updates SET 子句，已由服务层按白名单生成（只含允许列）
     */
    @Update("<script>" +
            "UPDATE companies SET ${updates}, updated_at = now(), version = version + 1 " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}" +
            "</script>")
    int updateWithVersion(@Param("updates") String updates,
                          @Param("id") Long id,
                          @Param("ownerId") Long ownerId,
                          @Param("expectedVersion") long expectedVersion);

    /** 归档：只对未归档行生效。返回受影响行数。 */
    @Update("UPDATE companies SET state = 'archived', archived_at = now()," +
            " archived_reason = #{reason}, archived_by = #{archivedBy}, version = version + 1," +
            " updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND archived_at IS NULL")
    int archive(@Param("id") Long id,
                @Param("ownerId") Long ownerId,
                @Param("reason") String reason,
                @Param("archivedBy") String archivedBy);

    /** 恢复：只对已归档且未合并的行生效。返回受影响行数。 */
    @Update("UPDATE companies SET state = 'active', archived_at = NULL, archived_reason = NULL," +
            " merged_into = NULL, version = version + 1, updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND archived_at IS NOT NULL" +
            " AND merged_into IS NULL")
    int restore(@Param("id") Long id,
                @Param("ownerId") Long ownerId);

    /** 域名占用查询（DUPLICATE_DOMAIN 409 的 details.companyId 来源）。 */
    @Select("<script>" +
            "SELECT id FROM companies WHERE owner_id = #{ownerId} AND domain = #{domain} " +
            "<if test='excludeId != null'> AND id &lt;&gt; #{excludeId} </if>" +
            "LIMIT 1" +
            "</script>")
    Long findDomainHolder(@Param("ownerId") Long ownerId,
                          @Param("domain") String domain,
                          @Param("excludeId") Long excludeId);

    /** Owner 范围内的单行读取（归属校验后使用，不用 BaseMapper.selectById——它不带 owner 过滤）。 */
    @Select("SELECT * FROM companies WHERE id = #{id} AND owner_id = #{ownerId}")
    Company findById(@Param("ownerId") Long ownerId, @Param("id") Long id);

    /**
     * 批量按域名读取（J20 海关导入：按 importer_domain 一次性解析公司关联，禁 N+1）。
     *
     * <p>只返回 domain 命中的行；调用方按 domain 建索引。域名比较用精确等值
     * （导入时已归一化：去协议、去 www、小写）。
     */
    @Select("<script>" +
            "SELECT * FROM companies WHERE owner_id = #{ownerId} AND domain IN " +
            "<foreach collection='domains' item='d' open='(' separator=',' close=')'>#{d}</foreach>" +
            "</script>")
    List<Company> findByDomains(@Param("ownerId") Long ownerId, @Param("domains") List<String> domains);

    /** 归一化名称占用查询（原始记录导入时的疑似重复检测）。 */
    @Select("SELECT id FROM companies WHERE owner_id = #{ownerId} AND normalized_name = #{normalizedName} LIMIT 1")
    Long findNormalizedNameHolder(@Param("ownerId") Long ownerId, @Param("normalizedName") String normalizedName);

    /** 一条聚合 SELECT 的结果行（total 与 A–D/unknown 计数）。 */
    class CompanyGradeAggregate {

        private long total;
        private long a;
        private long b;
        private long c;
        private long d;
        private long unknown;

        public long getTotal() {
            return total;
        }

        public void setTotal(long total) {
            this.total = total;
        }

        public long getA() {
            return a;
        }

        public void setA(long a) {
            this.a = a;
        }

        public long getB() {
            return b;
        }

        public void setB(long b) {
            this.b = b;
        }

        public long getC() {
            return c;
        }

        public void setC(long c) {
            this.c = c;
        }

        public long getD() {
            return d;
        }

        public void setD(long d) {
            this.d = d;
        }

        public long getUnknown() {
            return unknown;
        }

        public void setUnknown(long unknown) {
            this.unknown = unknown;
        }
    }
}
