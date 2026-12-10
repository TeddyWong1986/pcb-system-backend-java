package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailSuppression;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 抑制表 Mapper（email_suppressions，迁移 V11；J15 V14 增加 type/note/source/removed_*）。
 *
 * <p>J13 预检只读；J15 增加写入（insert）、分页列表、软删除与统计。
 */
@Mapper
public interface EmailSuppressionMapper extends BaseMapper<EmailSuppression> {

    /** 收件人在抑制表中（任一理由即命中；已人工移除的行不再拦截）。 */
    @Select("""
            SELECT COUNT(*) FROM email_suppressions
             WHERE owner_id = #{ownerId} AND email = #{email} AND removed_at IS NULL
            """)
    long countForEmail(@Param("ownerId") long ownerId, @Param("email") String email);

    @Select("""
            SELECT reason FROM email_suppressions
             WHERE owner_id = #{ownerId} AND email = #{email} AND removed_at IS NULL
            """)
    List<String> findReasons(@Param("ownerId") long ownerId, @Param("email") String email);

    /** 域名级抑制命中（type=DOMAIN 且 email=域名；已人工移除的行不拦截）。 */
    @Select("""
            SELECT reason FROM email_suppressions
             WHERE owner_id = #{ownerId} AND type = 'DOMAIN' AND email = #{domain}
               AND removed_at IS NULL
            """)
    List<String> findReasonsForDomain(@Param("ownerId") long ownerId, @Param("domain") String domain);

    /** 未删除抑制行（分页）。keyword 匹配 email；reason 精确过滤。 */
    @Select("""
            <script>
            SELECT * FROM email_suppressions
             WHERE owner_id = #{ownerId} AND removed_at IS NULL
             <if test="keyword != null and keyword != ''">
               AND email ILIKE '%' || #{keyword} || '%'
             </if>
             <if test="reason != null and reason != ''">
               AND reason = #{reason}
             </if>
             ORDER BY created_at DESC
             LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<EmailSuppression> findPage(@Param("ownerId") long ownerId,
                                    @Param("keyword") String keyword,
                                    @Param("reason") String reason,
                                    @Param("offset") int offset,
                                    @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM email_suppressions
             WHERE owner_id = #{ownerId} AND removed_at IS NULL
             <if test="keyword != null and keyword != ''">
               AND email ILIKE '%' || #{keyword} || '%'
             </if>
             <if test="reason != null and reason != ''">
               AND reason = #{reason}
             </if>
            </script>
            """)
    long countPage(@Param("ownerId") long ownerId,
                   @Param("keyword") String keyword,
                   @Param("reason") String reason);

    /** 各理由未删除行数（stats 卡）。 */
    @Select("""
            SELECT reason, COUNT(*) AS n FROM email_suppressions
             WHERE owner_id = #{ownerId} AND removed_at IS NULL
             GROUP BY reason
            """)
    List<ReasonCount> countByReason(@Param("ownerId") long ownerId);

    /** 已删除行数（stats 卡 removed）。 */
    @Select("""
            SELECT COUNT(*) FROM email_suppressions
             WHERE owner_id = #{ownerId} AND removed_at IS NOT NULL
            """)
    long countRemoved(@Param("ownerId") long ownerId);

    @Select("""
            SELECT * FROM email_suppressions
             WHERE owner_id = #{ownerId} AND id = #{id} AND removed_at IS NULL
            """)
    EmailSuppression findActiveById(@Param("ownerId") long ownerId, @Param("id") long id);

    @Update("""
            UPDATE email_suppressions
               SET removed_at = NOW(), removed_by = #{removedBy}
             WHERE owner_id = #{ownerId} AND id = #{id} AND removed_at IS NULL
            """)
    int softDelete(@Param("ownerId") long ownerId,
                   @Param("id") long id,
                   @Param("removedBy") String removedBy);

    /** 抑制行当前命中的 CRM 联系人（id/fullName/companyId）。 */
    @Select("""
            <script>
            SELECT ct.id::text, ct.full_name, ct.company_id::text
              FROM contacts ct
             WHERE ct.owner_id = #{ownerId}
               AND ct.archived_at IS NULL
               AND ct.email IS NOT NULL AND ct.email &lt;&gt; ''
               <if test="type == 'DOMAIN'">
                 AND split_part(lower(ct.email), '@', 2) = #{value}
               </if>
               <if test="type != 'DOMAIN'">
                 AND lower(ct.email) = #{value}
               </if>
            </script>
            """)
    List<SuppressedContact> findSuppressedContacts(@Param("ownerId") long ownerId,
                                                   @Param("type") String type,
                                                   @Param("value") String value);

    /** 抑制行的理由计数投影。 */
    record ReasonCount(String reason, long n) {
    }

    /** 命中联系人投影。 */
    record SuppressedContact(String id, String fullName, String companyId) {
    }
}
