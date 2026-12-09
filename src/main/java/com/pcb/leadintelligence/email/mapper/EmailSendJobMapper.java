package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 发送作业 Mapper（email_send_jobs，迁移 V11）。
 *
 * <p>{@code (owner_id, idempotency_key)} 唯一：重试同键返回同一作业。
 */
@Mapper
public interface EmailSendJobMapper extends BaseMapper<EmailSendJob> {

    @Insert("""
            INSERT INTO email_send_jobs
                (id, owner_id, account_id, company_id, contact_id, to_email, subject, body,
                 template_id, template_version, ai_generated, approval_id, fingerprint,
                 idempotency_key, status, checks, created_at, updated_at, version)
            VALUES
                (#{job.id}, #{job.ownerId}, #{job.accountId}, #{job.companyId}, #{job.contactId},
                 #{job.toEmail}, #{job.subject}, #{job.body},
                 #{job.templateId}, #{job.templateVersion}, #{job.aiGenerated},
                 #{job.approvalId}, #{job.fingerprint},
                 #{job.idempotencyKey}, #{job.status},
                 CAST(#{job.checks} AS JSONB), now(), now(), 0)
            """)
    int insert(@Param("job") EmailSendJob job);

    @Select("""
            SELECT * FROM email_send_jobs
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailSendJob findById(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 幂等重查：同键返回已存在的作业（QUEUED / 已终态）。 */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId} AND idempotency_key = #{idempotencyKey}
            """)
    EmailSendJob findByIdempotencyKey(@Param("ownerId") long ownerId,
                                      @Param("idempotencyKey") String idempotencyKey);

    @Update("""
            UPDATE email_send_jobs SET status = #{status}, error = #{error}, updated_at = now(),
                version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateStatus(@Param("ownerId") long ownerId,
                      @Param("id") long id,
                      @Param("status") String status,
                      @Param("error") String error);

    @Update("""
            UPDATE email_send_jobs SET message_id = #{messageId}, status = #{status},
                updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int markAccepted(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("messageId") String messageId,
                     @Param("status") String status);

    /** 预检结果落库（审批快照的 checks 引用）。 */
    @Update("""
            UPDATE email_send_jobs SET checks = CAST(#{checks} AS JSONB), updated_at = now(),
                version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateChecks(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("checks") String checks);

    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<EmailSendJob> findPage(@Param("ownerId") long ownerId,
                                @Param("limit") int limit,
                                @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM email_send_jobs WHERE owner_id = #{ownerId}")
    long count(@Param("ownerId") long ownerId);

    /** 作业列表按收件人/主题搜索（send-jobs 页过滤）。 */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND (#{keyword} IS NULL OR to_email ILIKE '%' || #{keyword} || '%'
                    OR subject ILIKE '%' || #{keyword} || '%')
             ORDER BY created_at DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<EmailSendJob> findPageFiltered(@Param("ownerId") long ownerId,
                                        @Param("keyword") String keyword,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND (#{keyword} IS NULL OR to_email ILIKE '%' || #{keyword} || '%'
                    OR subject ILIKE '%' || #{keyword} || '%')
            """)
    long countFiltered(@Param("ownerId") long ownerId, @Param("keyword") String keyword);

    /** 账号禁用时暂停其全部 QUEUED 作业（置 PAUSED）。 */
    @Update("""
            UPDATE email_send_jobs SET status = 'PAUSED', updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'QUEUED'
            """)
    int pauseJob(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 按状态计数（发送作业统计卡，一条分组查询）。 */
    @Select("""
            SELECT status AS status, COUNT(*) AS count
              FROM email_send_jobs
             WHERE owner_id = #{ownerId}
             GROUP BY status
            """)
    List<StatusCount> countByStatusForOwner(@Param("ownerId") long ownerId);

    /** 状态计数行（统计卡）。 */
    record StatusCount(String status, long count) {
    }
}
