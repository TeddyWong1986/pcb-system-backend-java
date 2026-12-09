package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailApproval;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 审批快照 Mapper（email_approvals，迁移 V11）。
 *
 * <p>不可变：写入后永不更新；过期即废弃。
 */
@Mapper
public interface EmailApprovalMapper extends BaseMapper<EmailApproval> {

    @Insert("""
            INSERT INTO email_approvals
                (id, owner_id, preview_id, approver_id, approver_email, fingerprint,
                 snapshot, expires_at, status, created_at)
            VALUES
                (#{approval.id}, #{approval.ownerId}, #{approval.previewId},
                 #{approval.approverId}, #{approval.approverEmail}, #{approval.fingerprint},
                 CAST(#{approval.snapshot} AS JSONB), #{approval.expiresAt}, 'APPROVED', now())
            """)
    int insert(@Param("approval") EmailApproval approval);

    @Select("""
            SELECT * FROM email_approvals
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailApproval findById(@Param("ownerId") long ownerId, @Param("id") long id);
}
