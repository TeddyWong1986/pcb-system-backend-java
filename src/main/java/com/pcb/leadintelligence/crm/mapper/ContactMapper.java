package com.pcb.leadintelligence.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.crm.domain.Contact;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * {@code contacts} Mapper：只负责 SQL，不承载业务规则。
 *
 * <p>列表查询把派生列（公司名、公司归档、公司 lead_status、跨公司同邮箱聚合）
 * 全部内联进同一条 SELECT：按页一次性算出，不按行发查询
 * （API-CONTRACT §4.2 查询预算：联系人列表最多 4 条业务 SELECT，与行数无关）。
 *
 * <p>筛选条件用「null = 未传」三态表达：{@code archivedFilter} 为 {@code Boolean}，
 * 缺省 null 表示不过滤归档状态（单公司端点用），{@code TRUE}/{@code FALSE} 分别只看归档/未归档。
 */
@Mapper
public interface ContactMapper extends BaseMapper<Contact> {

    /**
     * 分页查询联系人行（含公司与跨公司邮箱派生列）。
     *
     * @param archivedFilter null=不过滤；TRUE=只看归档；FALSE=只看未归档
     * @param orderBy        已由服务层按白名单映射好的 ORDER BY 片段
     */
    @Select("<script>" + SELECT_WITH_DERIVED + WHERE_CLAUSE + " ${orderBy}" +
            " LIMIT #{limit} OFFSET #{offset}" + "</script>")
    List<Contact> pageRows(@Param("ownerId") Long ownerId,
                           @Param("archivedFilter") Boolean archivedFilter,
                           @Param("companyId") Long companyId,
                           @Param("keyword") String keyword,
                           @Param("jobTitle") String jobTitle,
                           @Param("jobTitleOther") boolean jobTitleOther,
                           @Param("status") String status,
                           @Param("source") String source,
                           @Param("contactability") String contactability,
                           @Param("orderBy") String orderBy,
                           @Param("limit") int limit,
                           @Param("offset") int offset);

    /**
     * 统计：当前筛选条件（不含 contactability 过滤）下的 total 与资格分桶，
     * 一条聚合 SELECT 完成，与分页无关（契约 ContactStats 口径）。
     *
     * <p>{@code contactability} 恒传 null：分桶本身就是「按资格分布」，
     * 若再叠加资格过滤，其它桶会全部归零、统计失去意义。
     */
    @Select("<script>" +
            "SELECT COUNT(*) AS total, " +
            "  COUNT(*) FILTER (WHERE ct.archived_at IS NULL AND (" + OK_PREDICATE + ")) AS contactable, " +
            "  COUNT(*) FILTER (WHERE ct.archived_at IS NULL AND (" + UNVERIFIED_PREDICATE + ")) AS unverified, " +
            "  COUNT(*) FILTER (WHERE ct.archived_at IS NULL AND (" + BLOCKED_PREDICATE + ")) AS blocked, " +
            "  COUNT(*) FILTER (WHERE ct.archived_at IS NULL AND (" + NO_EMAIL_PREDICATE + ")) AS no_email " +
            "FROM contacts ct " +
            "LEFT JOIN companies co ON co.id = ct.company_id AND co.owner_id = ct.owner_id " +
            WHERE_CLAUSE +
            "</script>")
    ContactAggregate aggregateStats(@Param("ownerId") Long ownerId,
                                    @Param("archivedFilter") Boolean archivedFilter,
                                    @Param("companyId") Long companyId,
                                    @Param("keyword") String keyword,
                                    @Param("jobTitle") String jobTitle,
                                    @Param("jobTitleOther") boolean jobTitleOther,
                                    @Param("status") String status,
                                    @Param("source") String source,
                                    @Param("contactability") String contactability);

    /** 归档联系人总数（不受筛选影响，契约 ContactStats.archived 冻结口径）。 */
    @Select("SELECT COUNT(*) FROM contacts WHERE owner_id = #{ownerId} AND archived_at IS NOT NULL")
    long countArchived(@Param("ownerId") Long ownerId);

    /**
     * 乐观锁更新（部分列）。返回受影响行数：0 = 版本冲突、不存在或已归档（调用方再区分）。
     *
     * @param updates SET 子句，已由服务层按白名单生成
     */
    @Update("<script>" +
            "UPDATE contacts SET ${updates}, updated_at = now(), version = version + 1 " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND version = #{expectedVersion}" +
            " AND archived_at IS NULL" +
            "</script>")
    int updateWithVersion(@Param("updates") String updates,
                          @Param("id") Long id,
                          @Param("ownerId") Long ownerId,
                          @Param("expectedVersion") long expectedVersion);

    /** 归档：只对未归档行生效。 */
    @Update("UPDATE contacts SET archived_at = now(), archived_reason = #{reason}," +
            " archived_by = #{archivedBy}, version = version + 1, updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND archived_at IS NULL")
    int archive(@Param("id") Long id,
                @Param("ownerId") Long ownerId,
                @Param("reason") String reason,
                @Param("archivedBy") String archivedBy);

    /** 恢复：只对已归档行生效。 */
    @Update("UPDATE contacts SET archived_at = NULL, archived_reason = NULL, archived_by = NULL," +
            " version = version + 1, updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId} AND archived_at IS NOT NULL")
    int restore(@Param("id") Long id, @Param("ownerId") Long ownerId);

    /** J15：抑制名单同步联系人邮箱状态（系统推导，非用户编辑；无乐观锁要求）。 */
    @Update("UPDATE contacts SET email_status = #{status}, updated_at = now() " +
            "WHERE id = #{id} AND owner_id = #{ownerId}")
    int updateEmailStatus(@Param("id") Long id,
                          @Param("ownerId") Long ownerId,
                          @Param("status") String status);

    /**
     * 同公司内邮箱占用查询（DUPLICATE_CONTACT_EMAIL 409 的 details.contactId 来源）。
     * 大小写不敏感，忽略已归档行（与部分唯一索引口径一致）。
     */
    @Select("<script>" +
            "SELECT id FROM contacts WHERE owner_id = #{ownerId} AND company_id = #{companyId} " +
            "AND lower(email) = lower(#{email}) AND archived_at IS NULL " +
            "<if test='excludeId != null'> AND id &lt;&gt; #{excludeId} </if>" +
            "LIMIT 1" +
            "</script>")
    Long findEmailHolder(@Param("ownerId") Long ownerId,
                         @Param("companyId") Long companyId,
                         @Param("email") String email,
                         @Param("excludeId") Long excludeId);

    /** 跨公司同邮箱的其他公司 ID（只提示不阻断，D-M1-22）。 */
    @Select("SELECT DISTINCT other.company_id FROM contacts other " +
            "WHERE other.owner_id = #{ownerId} AND lower(other.email) = lower(#{email}) " +
            "AND other.company_id <> #{companyId} AND other.archived_at IS NULL")
    List<Long> findCrossCompanyIds(@Param("ownerId") Long ownerId,
                                   @Param("companyId") Long companyId,
                                   @Param("email") String email);

    /** Owner 范围内的单行读取（归属校验后使用，不用 BaseMapper.selectById——它不带 owner 过滤）。 */
    @Select(SELECT_WITH_DERIVED + " WHERE ct.id = #{id} AND ct.owner_id = #{ownerId}")
    Contact findById(@Param("ownerId") Long ownerId, @Param("id") Long id);

    /** 按域名精确查找 Owner 下未归档公司（CSV 导入只按域名匹配，绝不按名称）。 */
    @Select("SELECT id FROM companies WHERE owner_id = #{ownerId} AND lower(domain) = lower(#{domain})" +
            " AND archived_at IS NULL ORDER BY id LIMIT 1")
    Long findActiveCompanyByDomain(@Param("ownerId") Long ownerId, @Param("domain") String domain);

    /** J16：某公司下的未归档联系人（停止矩阵复检、公司级级联停止用）。 */
    @Select(SELECT_WITH_DERIVED + " WHERE ct.company_id = #{companyId} AND ct.owner_id = #{ownerId}" +
            " AND ct.archived_at IS NULL ORDER BY ct.id")
    List<Contact> findByCompany(@Param("ownerId") Long ownerId, @Param("companyId") Long companyId);

    /** J16：按邮箱在 Owner 范围内找联系人（退订/退信/回复命中时定位受影响公司）。 */
    @Select(SELECT_WITH_DERIVED + " WHERE ct.owner_id = #{ownerId}" +
            " AND lower(ct.email) = lower(#{email}) AND ct.archived_at IS NULL" +
            " ORDER BY ct.id LIMIT 1")
    Contact findByOwnerAndEmail(@Param("ownerId") Long ownerId, @Param("email") String email);

    // ------------------------------------------------------------------ SQL 片段常量

    /** 列表行 + 派生列（公司与跨公司同邮箱）。 */
    String SELECT_WITH_DERIVED = "SELECT ct.*, " +
            "  co.company_name AS company_name, " +
            "  (co.archived_at IS NOT NULL) AS company_archived, " +
            "  co.lead_status AS company_lead_status, " +
            "  co.country_code AS company_country_code, " +
            "  (SELECT string_agg(DISTINCT other.company_id::text, ',') FROM contacts other " +
            "     WHERE ct.email IS NOT NULL AND other.owner_id = ct.owner_id " +
            "       AND lower(other.email) = lower(ct.email) " +
            "       AND other.company_id != ct.company_id AND other.archived_at IS NULL) AS cross_company_email " +
            "FROM contacts ct " +
            "LEFT JOIN companies co ON co.id = ct.company_id AND co.owner_id = ct.owner_id ";

    /** 职位清单的 SQL 字面量（服务端常量，不含用户输入）。 */
    String JOB_TITLE_LITERALS = "'Purchasing Manager','Procurement Manager','Purchasing Director'," +
            "'Supply Chain Manager','Sourcing Manager','Hardware Engineer','Engineering Manager','CEO / Founder'";

    // 资格谓词：与 ContactEnums.Contactability.of 严格同序（先公司 DO_NOT_CONTACT，再邮箱）。
    // 声明顺序在 WHERE_CLAUSE 之前——接口常量是静态初始化，前向引用不合法。
    String NOT_DO_NOT_CONTACT = "co.lead_status IS DISTINCT FROM 'DO_NOT_CONTACT'";
    String HAS_EMAIL = "ct.email IS NOT NULL AND ct.email != ''";
    String OK_PREDICATE = NOT_DO_NOT_CONTACT + " AND " + HAS_EMAIL +
            " AND ct.email_status IS DISTINCT FROM 'UNSUBSCRIBED'" +
            " AND ct.email_status IS DISTINCT FROM 'BOUNCED'" +
            " AND ct.email_status IS DISTINCT FROM 'INVALID'" +
            " AND ct.email_status IS DISTINCT FROM 'UNVERIFIED'";
    String UNVERIFIED_PREDICATE = NOT_DO_NOT_CONTACT + " AND " + HAS_EMAIL +
            " AND ct.email_status = 'UNVERIFIED'";
    String BLOCKED_PREDICATE = "co.lead_status = 'DO_NOT_CONTACT'" +
            " OR (" + HAS_EMAIL + " AND ct.email_status IN ('UNSUBSCRIBED','BOUNCED','INVALID'))";
    String NO_EMAIL_PREDICATE = NOT_DO_NOT_CONTACT + " AND (ct.email IS NULL OR ct.email = '')";

    /** 共享 WHERE（列表与统计口径必须一致）。 */
    String WHERE_CLAUSE = "<where>" +
            "  <if test='ownerId != null'> AND ct.owner_id = #{ownerId} </if>" +
            "  <if test='archivedFilter != null and archivedFilter'> AND ct.archived_at IS NOT NULL </if>" +
            "  <if test='archivedFilter != null and !archivedFilter'> AND ct.archived_at IS NULL </if>" +
            "  <if test='companyId != null'> AND ct.company_id = #{companyId} </if>" +
            "  <if test='keyword != null'> AND (ct.full_name ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR ct.email ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR ct.job_title ILIKE CONCAT('%', #{keyword}, '%')" +
            "       OR co.company_name ILIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "  <if test='jobTitleOther'>" +
            "    AND (ct.job_title IS NULL OR ct.job_title NOT IN (" + JOB_TITLE_LITERALS + ")) </if>" +
            "  <if test='!jobTitleOther and jobTitle != null'> AND ct.job_title = #{jobTitle} </if>" +
            "  <if test='status != null and status == \"NONE\"'> AND (ct.email IS NULL OR ct.email = '') </if>" +
            "  <if test='status != null and status != \"NONE\"'> AND ct.email_status = #{status} </if>" +
            "  <if test='source != null'> AND ct.source = #{source} </if>" +
            "  <if test='contactability != null and contactability == \"ARCHIVED\"'>" +
            "    AND ct.archived_at IS NOT NULL </if>" +
            "  <if test='contactability != null and contactability == \"OK\"'> AND (" + OK_PREDICATE + ") </if>" +
            "  <if test='contactability != null and contactability == \"UNVERIFIED\"'> AND (" +
            UNVERIFIED_PREDICATE + ") </if>" +
            "  <if test='contactability != null and contactability == \"BLOCKED\"'> AND (" +
            BLOCKED_PREDICATE + ") </if>" +
            "  <if test='contactability != null and contactability == \"NO_EMAIL\"'> AND (" +
            NO_EMAIL_PREDICATE + ") </if>" +
            "</where>";

    /** 一条聚合 SELECT 的结果行（total 与资格分桶）。 */
    class ContactAggregate {

        private long total;
        private long contactable;
        private long unverified;
        private long blocked;
        private long noEmail;

        public long getTotal() {
            return total;
        }

        public void setTotal(long total) {
            this.total = total;
        }

        public long getContactable() {
            return contactable;
        }

        public void setContactable(long contactable) {
            this.contactable = contactable;
        }

        public long getUnverified() {
            return unverified;
        }

        public void setUnverified(long unverified) {
            this.unverified = unverified;
        }

        public long getBlocked() {
            return blocked;
        }

        public void setBlocked(long blocked) {
            this.blocked = blocked;
        }

        public long getNoEmail() {
            return noEmail;
        }

        public void setNoEmail(long noEmail) {
            this.noEmail = noEmail;
        }
    }
}
