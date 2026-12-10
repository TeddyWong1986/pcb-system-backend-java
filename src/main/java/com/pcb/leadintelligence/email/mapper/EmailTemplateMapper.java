package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailTemplate;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 邮件模板 Mapper（email_templates，迁移 V11）。
 *
 * <p>模板正文/主题变更追加版本账本行后推进 {@code version}（当前行即最新内容）。
 */
@Mapper
public interface EmailTemplateMapper extends BaseMapper<EmailTemplate> {

    @Insert("""
            INSERT INTO email_templates
                (id, owner_id, template_name, category, language, subject, body,
                 enabled, usage_count, version, created_at, updated_at)
            VALUES
                (#{template.id}, #{template.ownerId}, #{template.templateName}, #{template.category},
                 #{template.language}, #{template.subject}, #{template.body},
                 TRUE, 0, 1, now(), now())
            """)
    int insert(@Param("template") EmailTemplate template);

    /** 内容变更：更新当前行并推进版本号（版本账本行由 EmailTemplateVersionMapper 写入）。 */
    @Update("""
            UPDATE email_templates SET
                template_name = #{template.templateName},
                category      = #{template.category},
                language      = #{template.language},
                subject       = #{template.subject},
                body          = #{template.body},
                enabled       = COALESCE(#{template.enabled}, TRUE),
                version       = version + 1,
                updated_at    = now()
             WHERE id = #{template.id} AND owner_id = #{template.ownerId}
            """)
    int updateContent(@Param("template") EmailTemplate template);

    @Update("""
            UPDATE email_templates SET enabled = #{enabled}, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateEnabled(@Param("ownerId") long ownerId,
                       @Param("id") long id,
                       @Param("enabled") boolean enabled);

    @Select("""
            SELECT * FROM email_templates
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailTemplate findById(@Param("ownerId") long ownerId, @Param("id") long id);

    @Select("""
            SELECT * FROM email_templates
             WHERE owner_id = #{ownerId}
               AND (CAST(#{category} AS varchar) IS NULL OR category = CAST(#{category} AS varchar))
             ORDER BY created_at DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<EmailTemplate> findPage(@Param("ownerId") long ownerId,
                                 @Param("category") String category,
                                 @Param("limit") int limit,
                                 @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) FROM email_templates
             WHERE owner_id = #{ownerId}
               AND (CAST(#{category} AS varchar) IS NULL OR category = CAST(#{category} AS varchar))
            """)
    long count(@Param("ownerId") long ownerId, @Param("category") String category);

    /** 模板被发送作业引用时递增 usage_count（审计统计，不影响审批）。 */
    @Update("""
            UPDATE email_templates SET usage_count = usage_count + 1, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int incrementUsage(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 被 QUEUED/SENT 作业引用数（删除前检查）。 */
    @Select("""
            SELECT COUNT(*) FROM email_send_jobs
             WHERE template_id = #{id} AND owner_id = #{ownerId}
               AND state IN ('QUEUED', 'SENT')
            """)
    long countUsage(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 物理删除（仅未被引用时调用）。 */
    @org.apache.ibatis.annotations.Delete("""
            DELETE FROM email_templates WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int deleteOwned(@Param("ownerId") long ownerId, @Param("id") long id);
}
