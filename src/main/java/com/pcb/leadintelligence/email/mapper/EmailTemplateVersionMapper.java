package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailTemplateVersion;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 模板版本账本 Mapper（email_template_versions，迁移 V11）。
 *
 * <p>不可变：行一旦写入永不更新。
 */
@Mapper
public interface EmailTemplateVersionMapper extends BaseMapper<EmailTemplateVersion> {

    @Insert("""
            INSERT INTO email_template_versions
                (id, template_id, version, subject, body, changed_fields, created_by, created_at)
            VALUES
                (#{version.id}, #{version.templateId}, #{version.version},
                 #{version.subject}, #{version.body}, CAST(#{version.changedFields} AS JSONB),
                 #{version.createdBy}, now())
            """)
    int insert(@Param("version") EmailTemplateVersion version);

    @Select("""
            SELECT * FROM email_template_versions
             WHERE template_id = #{templateId}
             ORDER BY version DESC
            """)
    List<EmailTemplateVersion> findHistory(@Param("templateId") long templateId);
}
