package com.pcb.leadintelligence.datacenter.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 人工合并的公司侧写入（duplicate review MERGE / KEEP_B 处置）。
 *
 * <p>合并语义对齐原型 mock-datacenter.js 的 {@code archiveCompany}：
 * 保留方（keep）吸收被合并方（loser）的来源与联系人，loser 归档并记 {@code merged_into}；
 * 原始记录 {@code raw_data.company_id} 改指保留方——合并后来源和历史可追溯，
 * 原始记录保持可读（API-CONTRACT §3 完成标准）。
 */
@Mapper
public interface CompanyMergeMapper {

    /** 归档 loser：记归档时间、原因与合并目标（fk/ck 约束保证只有归档行可带 merged_into）。 */
    @Update("""
            UPDATE companies
               SET archived_at = #{at}, archived_reason = #{reason}, merged_into = #{keepId},
                   updated_at = #{at}
             WHERE id = #{loserId} AND owner_id = #{ownerId}
            """)
    int archiveLoser(@Param("ownerId") long ownerId,
                    @Param("loserId") long loserId,
                    @Param("keepId") Long keepId,
                    @Param("reason") String reason,
                    @Param("at") java.time.OffsetDateTime at);

    /** loser 的联系人改挂保留方（合并不丢联系人）。 */
    @Update("""
            UPDATE contacts
               SET company_id = #{keepId}, updated_at = #{at}
             WHERE company_id = #{loserId} AND owner_id = #{ownerId}
            """)
    int reassignContacts(@Param("ownerId") long ownerId,
                         @Param("loserId") long loserId,
                         @Param("keepId") long keepId,
                         @Param("at") java.time.OffsetDateTime at);

    /**
     * loser 的来源记录复制到保留方（raw_id 唯一键兜底：保留方已有的 raw_id 不重复复制）。
     * 来源回溯因此完整：合并后从保留方仍能查回全部来源行。
     */
    @Update("""
            INSERT INTO company_sources
                (id, owner_id, company_id, raw_id, source_type, source_label, provider,
                 source_url, provider_record_id, collected_at, license_basis, link, task_id,
                 import_id, status, merged_company_id, created_at)
            SELECT s.id, s.owner_id, #{keepId}, s.raw_id, s.source_type, s.source_label, s.provider,
                   s.source_url, s.provider_record_id, s.collected_at, s.license_basis, s.link,
                   s.task_id, s.import_id, s.status, s.merged_company_id, s.created_at
              FROM company_sources s
             WHERE s.owner_id = #{ownerId} AND s.company_id = #{loserId}
               AND NOT EXISTS (SELECT 1 FROM company_sources k
                                WHERE k.owner_id = s.owner_id AND k.raw_id = s.raw_id)
            """)
    int copySources(@Param("ownerId") long ownerId,
                    @Param("loserId") long loserId,
                    @Param("keepId") long keepId);

    /** loser 名下的原始记录 company_id 改指保留方（原始记录保持可读，关联不丢）。 */
    @Update("""
            UPDATE raw_data
               SET company_id = #{keepId}, updated_at = #{at}
             WHERE company_id = #{loserId} AND owner_id = #{ownerId}
            """)
    int reassignRawRecords(@Param("ownerId") long ownerId,
                           @Param("loserId") long loserId,
                           @Param("keepId") long keepId,
                           @Param("at") java.time.OffsetDateTime at);

    /** 保留方字段覆盖（合并字段选择：domain/email/countryCode/companyType/phone/companyName）。 */
    @Update("""
            UPDATE companies
               SET company_name = #{companyName}, domain = #{domain}, email = #{email},
                   country_code = #{countryCode}, country_name = #{countryName},
                   company_type = #{companyType}, phone = #{phone}, website = #{website},
                   updated_at = #{at}
             WHERE id = #{companyId} AND owner_id = #{ownerId}
            """)
    int applyFields(@Param("ownerId") long ownerId,
                    @Param("companyId") long companyId,
                    @Param("companyName") String companyName,
                    @Param("domain") String domain,
                    @Param("email") String email,
                    @Param("countryCode") String countryCode,
                    @Param("countryName") String countryName,
                    @Param("companyType") String companyType,
                    @Param("phone") String phone,
                    @Param("website") String website,
                    @Param("at") java.time.OffsetDateTime at);
}
