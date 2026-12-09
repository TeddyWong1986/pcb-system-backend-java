package com.pcb.leadintelligence.export.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 导出查询 Mapper：只写 SQL，按数据集分批读取。
 *
 * <p>铁律：**列白名单在服务端**（{@code ExportDatasetRegistry}），SQL 里只 SELECT 白名单列；
 * 请求参数里的任何列名都不会进入 SQL。归属条件 {@code owner_id} 永远由服务端从 JWT 注入，
 * 客户端无法影响。
 *
 * <p>过滤语义与列表接口一致（lead_status/source/lead_grade/country_code/keyword 等），
 * 保持筛选语义（API-CONTRACT「设置」：导出保持筛选/选择语义）。
 */
@Mapper
public interface ExportMapper {

    /** 公司导出：未归档行（keyset 分批：id > afterId）。列名别名 camelCase 与 API 契约一致。 */
    @Select("SELECT id, company_name AS \"companyName\", domain, country_code AS \"countryCode\"," +
            "        lead_status AS \"leadStatus\", lead_grade AS \"leadGrade\", source," +
            "        source_label AS \"sourceLabel\", email, region, revenue_period AS \"revenuePeriod\"," +
            "        revenue_source AS \"revenueSource\", completeness," +
            "        archived_at AS \"archivedAt\", created_at AS \"createdAt\" " +
            "FROM companies WHERE owner_id = #{ownerId} AND archived_at IS NULL AND id > #{afterId} " +
            "ORDER BY id LIMIT #{limit}")
    List<Map<String, Object>> exportCompaniesPage(@Param("ownerId") Long ownerId,
                                                   @Param("afterId") long afterId,
                                                   @Param("limit") int limit);

    /** 公司导出：筛选条件（白名单列等值匹配；keyword 走名称模糊）。 */
    @Select("<script>" +
            "SELECT id, company_name AS \"companyName\", domain, country_code AS \"countryCode\"," +
            "       lead_status AS \"leadStatus\", lead_grade AS \"leadGrade\", source," +
            "       source_label AS \"sourceLabel\", email, region, revenue_period AS \"revenuePeriod\"," +
            "       revenue_source AS \"revenueSource\", completeness," +
            "       archived_at AS \"archivedAt\", created_at AS \"createdAt\" " +
            "FROM companies WHERE owner_id = #{ownerId} AND archived_at IS NULL AND id > #{afterId} " +
            "  <if test='leadStatus != null'> AND lead_status = #{leadStatus} </if>" +
            "  <if test='source != null'> AND source = #{source} </if>" +
            "  <if test='leadGrade != null'> AND lead_grade = #{leadGrade} </if>" +
            "  <if test='countryCode != null'> AND country_code = #{countryCode} </if>" +
            "  <if test='keyword != null and keyword != \"\"'> AND company_name ILIKE '%' || #{keyword} || '%' </if>" +
            "ORDER BY id LIMIT #{limit}" +
            "</script>")
    List<Map<String, Object>> exportCompaniesPageFiltered(@Param("ownerId") Long ownerId,
                                                          @Param("afterId") long afterId,
                                                          @Param("leadStatus") String leadStatus,
                                                          @Param("source") String source,
                                                          @Param("leadGrade") String leadGrade,
                                                          @Param("countryCode") String countryCode,
                                                          @Param("keyword") String keyword,
                                                          @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM companies WHERE owner_id = #{ownerId} AND archived_at IS NULL")
    long countCompanies(@Param("ownerId") Long ownerId);

    @Select("<script>" +
            "SELECT COUNT(*) FROM companies WHERE owner_id = #{ownerId} AND archived_at IS NULL " +
            "  <if test='leadStatus != null'> AND lead_status = #{leadStatus} </if>" +
            "  <if test='source != null'> AND source = #{source} </if>" +
            "  <if test='leadGrade != null'> AND lead_grade = #{leadGrade} </if>" +
            "  <if test='countryCode != null'> AND country_code = #{countryCode} </if>" +
            "  <if test='keyword != null and keyword != \"\"'> AND company_name ILIKE '%' || #{keyword} || '%' </if>" +
            "</script>")
    long countCompaniesFiltered(@Param("ownerId") Long ownerId,
                                @Param("leadStatus") String leadStatus,
                                @Param("source") String source,
                                @Param("leadGrade") String leadGrade,
                                @Param("countryCode") String countryCode,
                                @Param("keyword") String keyword);

    /** 联系人导出：未归档行（keyset 分批）。 */
    @Select("SELECT id, company_id AS \"companyId\", full_name AS \"fullName\", job_title AS \"jobTitle\"," +
            "        email, email_status AS \"emailStatus\", phone, country," +
            "        archived_at AS \"archivedAt\", created_at AS \"createdAt\" " +
            "FROM contacts WHERE owner_id = #{ownerId} AND archived_at IS NULL AND id > #{afterId} " +
            "ORDER BY id LIMIT #{limit}")
    List<Map<String, Object>> exportContactsPage(@Param("ownerId") Long ownerId,
                                                 @Param("afterId") long afterId,
                                                 @Param("limit") int limit);

    @Select("<script>" +
            "SELECT id, company_id AS \"companyId\", full_name AS \"fullName\", job_title AS \"jobTitle\"," +
            "       email, email_status AS \"emailStatus\", phone, country," +
            "       archived_at AS \"archivedAt\", created_at AS \"createdAt\" " +
            "FROM contacts WHERE owner_id = #{ownerId} AND archived_at IS NULL AND id > #{afterId} " +
            "  <if test='emailStatus != null'> AND email_status = #{emailStatus} </if>" +
            "  <if test='companyId != null'> AND company_id = #{companyId} </if>" +
            "ORDER BY id LIMIT #{limit}" +
            "</script>")
    List<Map<String, Object>> exportContactsPageFiltered(@Param("ownerId") Long ownerId,
                                                         @Param("afterId") long afterId,
                                                         @Param("emailStatus") String emailStatus,
                                                         @Param("companyId") Long companyId,
                                                         @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM contacts WHERE owner_id = #{ownerId} AND archived_at IS NULL")
    long countContacts(@Param("ownerId") Long ownerId);

    @Select("<script>" +
            "SELECT COUNT(*) FROM contacts WHERE owner_id = #{ownerId} AND archived_at IS NULL " +
            "  <if test='emailStatus != null'> AND email_status = #{emailStatus} </if>" +
            "  <if test='companyId != null'> AND company_id = #{companyId} </if>" +
            "</script>")
    long countContactsFiltered(@Param("ownerId") Long ownerId,
                               @Param("emailStatus") String emailStatus,
                               @Param("companyId") Long companyId);
}
