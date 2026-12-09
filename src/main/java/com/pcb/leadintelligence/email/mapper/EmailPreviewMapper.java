package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailPreview;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 预览 Mapper（email_previews，迁移 V11）。
 *
 * <p>预览载荷不可变：previewId 绑定指纹，send 携带 previewId 时按指纹比对。
 */
@Mapper
public interface EmailPreviewMapper extends BaseMapper<EmailPreview> {

    @Insert("""
            INSERT INTO email_previews (id, owner_id, fingerprint, payload, expires_at, created_at)
            VALUES
                (#{preview.id}, #{preview.ownerId}, #{preview.fingerprint},
                 CAST(#{preview.payload} AS JSONB), #{preview.expiresAt}, now())
            """)
    int insert(@Param("preview") EmailPreview preview);

    @Select("""
            SELECT * FROM email_previews
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailPreview findById(@Param("ownerId") long ownerId, @Param("id") long id);
}
