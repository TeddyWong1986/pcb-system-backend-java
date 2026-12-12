package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 发送作业 Mapper（email_send_jobs，迁移 V11 + V12）。
 *
 * <p>{@code (owner_id, idempotency_key)} 唯一：重试同键返回同一作业。
 *
 * <h2>J15 发送权栅栏</h2>
 * {@link #claimCandidates} 只是候选发现（可能读到已被暂停/取消的作业），
 * 真正的抢占在 {@link #claimOne}：以 {@code status='QUEUED'} 为条件的原子更新，
 * 带 fencing token（leaseToken）——多个 Worker 并发时只有一个能 claim 成功，
 * 其余读到 0 行直接跳过。claim 成功后作业进入 SENDING，期间暂停/取消均被栅栏拒绝。
 */
@Mapper
public interface EmailSendJobMapper extends BaseMapper<EmailSendJob> {

    @Insert("""
            INSERT INTO email_send_jobs
                (id, owner_id, account_id, company_id, contact_id, to_email, subject, body,
                 template_id, template_version, ai_generated, approval_id, fingerprint,
                 idempotency_key, status, checks, campaign_id, message_id,
                 attempt, max_attempts, created_at, updated_at, version)
            VALUES
                (#{job.id}, #{job.ownerId}, #{job.accountId}, #{job.companyId}, #{job.contactId},
                 #{job.toEmail}, #{job.subject}, #{job.body},
                 #{job.templateId}, #{job.templateVersion}, #{job.aiGenerated},
                 #{job.approvalId}, #{job.fingerprint},
                 #{job.idempotencyKey}, #{job.status},
                 CAST(#{job.checks} AS JSONB), #{job.campaignId}, #{job.messageId},
                 COALESCE(#{job.attempt}, 0), COALESCE(#{job.maxAttempts}, 5), now(), now(), 0)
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
               AND (CAST(#{keyword} AS varchar) IS NULL OR to_email ILIKE '%' || CAST(#{keyword} AS varchar) || '%'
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
               AND (CAST(#{keyword} AS varchar) IS NULL OR to_email ILIKE '%' || CAST(#{keyword} AS varchar) || '%'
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

    // ---------------------------------------------------------------------
    // J15（V12 迁移）：Worker 抢占、SMTP 三分法与人工核对
    // ---------------------------------------------------------------------

    /**
     * 候选发现（不是抢占）：到点可发的 QUEUED 作业。
     *
     * <p>候选可能被并发 Worker 抢占、或在读取后被暂停/取消，真正的抢占在
     * {@link #claimOne}（{@code status='QUEUED'} 条件栅栏）。这里不锁行，
     * 避免长事务持有行锁拖慢受理路径。
     */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND status = 'QUEUED'
               AND (next_attempt_at IS NULL OR next_attempt_at <= now())
               AND (schedule_at IS NULL OR schedule_at <= now())
             ORDER BY created_at
             LIMIT #{limit}
            """)
    List<EmailSendJob> claimCandidates(@Param("ownerId") long ownerId,
                                       @Param("limit") int limit);

    /**
     * 抢占发送权：原子条件更新，只有仍处 QUEUED 的作业能被 claim。
     *
     * <p>写 fencing token（leaseToken）与租约到期时间；claim 成功即作业进入
     * SENDING。返回受影响行数：0 = 已被其他 Worker 抢占/已暂停/已取消，跳过。
     * 双重校验结果（workerChecks）随 claim 一起落库（入队前与发信前双检留痕）。
     */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'SENDING', lease_owner = #{leaseOwner}, lease_token = CAST(#{leaseToken} AS uuid),
                   lease_expires_at = now() + interval '5 minutes',
                   attempt = attempt + 1,
                   worker_checks = CAST(#{workerChecks} AS JSONB),
                   next_attempt_at = NULL, error = NULL,
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'QUEUED'
            """)
    int claimOne(@Param("ownerId") long ownerId,
                 @Param("id") long id,
                 @Param("leaseOwner") String leaseOwner,
                 @Param("leaseToken") String leaseToken,
                 @Param("workerChecks") String workerChecks);

    /** 明确接受：记录 SMTP 接受事实（服务器 Message-ID）与发送时间。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'ACCEPTED', smtp_message_id = #{smtpMessageId}, sent_at = now(),
                   error = NULL, blocked_reason = NULL,
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'SENDING'
            """)
    int markAccepted(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("smtpMessageId") String smtpMessageId);

    /**
     * 明确失败：{@code retryable=true} 且未达上限时退回 QUEUED 并排退避重试
     * （next_attempt_at），同时保留错误原因；达上限或不可重试时终态 FAILED。
     */
    @Update("""
            UPDATE email_send_jobs
               SET status = #{status}, error = #{error},
                   next_attempt_at = #{nextAttemptAt},
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'SENDING'
            """)
    int markFailed(@Param("ownerId") long ownerId,
                   @Param("id") long id,
                   @Param("status") String status,
                   @Param("error") String error,
                   @Param("nextAttemptAt") OffsetDateTime nextAttemptAt);

    /** 结果未知：停止盲目重发，UNKNOWN 终态留人工核对（保留错误与 Message-ID）。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'UNKNOWN', error = #{error},
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'SENDING'
            """)
    int markUnknown(@Param("ownerId") long ownerId,
                    @Param("id") long id,
                    @Param("error") String error);

    /** 业务拦截：抑制/未处理回复/失效审批等，保留可审计原因。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'BLOCKED', blocked_reason = #{blockedReason}, error = NULL,
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'QUEUED'
            """)
    int markBlocked(@Param("ownerId") long ownerId,
                    @Param("id") long id,
                    @Param("blockedReason") String blockedReason);

    /**
     * 恢复批次时逐人重校验拦截：暂停中的作业直接终态 BLOCKED。
     *
     * <p>与 {@link #markBlocked} 的区别：后者只接受 QUEUED，而恢复路径上的作业
     * 处于 PAUSED。原因同时写入 blocked_reason 与 error，前端抽屉与运维排查
     * 都能看到「为什么恢复时被拦」。
     */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'BLOCKED', blocked_reason = #{reason}, error = #{reason},
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'PAUSED'
            """)
    int blockPausedJob(@Param("ownerId") long ownerId,
                       @Param("id") long id,
                       @Param("reason") String reason);

    /** 取消：仅未开始的作业可取消（SENDING/已终态由调用方拒绝）。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'CANCELLED', updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
               AND status IN ('QUEUED', 'PAUSED')
            """)
    int markCancelled(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 恢复：PAUSED → QUEUED（人工确认审批/停止条件已解除后）。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = 'QUEUED', next_attempt_at = NULL, updated_at = now(),
                   version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'PAUSED'
            """)
    int resumeJob(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 人工核对结果落库（SENT / NOT_SENT），UNKNOWN 作业保留审计留痕。 */
    @Update("""
            UPDATE email_send_jobs
               SET status = #{status}, reconcile = CAST(#{reconcile} AS JSONB),
                   error = #{error}, updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'UNKNOWN'
            """)
    int reconcile(@Param("ownerId") long ownerId,
                  @Param("id") long id,
                  @Param("status") String status,
                  @Param("reconcile") String reconcile,
                  @Param("error") String error);

    /** Campaign 维度作业列表（详情抽屉按 campaign_id 过滤）。 */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId} AND campaign_id = #{campaignId}
             ORDER BY created_at
            """)
    List<EmailSendJob> findByCampaign(@Param("ownerId") long ownerId,
                                      @Param("campaignId") long campaignId);

    /** Campaign 关联回写（受理时作业先落库，随后补 campaign_id）。 */
    @Update("""
            UPDATE email_send_jobs SET campaign_id = #{campaignId}, updated_at = now(),
                version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int linkCampaign(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("campaignId") long campaignId);

    /**
     * 今日已消耗发送额度（ACCEPTED/FAILED/UNKNOWN 计为已尝试；BLOCKED/QUEUED/PAUSED/CANCELLED 不计）。
     *
     * <p>日界线按数据库服务器本地日切（日界线/并发预留 TBD-17，默认实现待冻结后调整）。
     */
    @Select("""
            SELECT COUNT(*) FROM email_send_jobs
             WHERE owner_id = #{ownerId}
               AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
               AND created_at >= date_trunc('day', now())
            """)
    long countAttemptedToday(@Param("ownerId") long ownerId);

    /**
     * Worker 全局候选发现（不带 ownerId：系统级 Worker 跨 Owner 抢占）。
     *
     * <p>仅候选发现；真正抢占在 {@link #claimOne}（status='QUEUED' 条件栅栏）。
     */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE status = 'QUEUED'
               AND (next_attempt_at IS NULL OR next_attempt_at <= now())
               AND (schedule_at IS NULL OR schedule_at <= now())
             ORDER BY created_at
             LIMIT #{limit}
            """)
    List<EmailSendJob> findClaimCandidatesAll(@Param("limit") int limit);

    // ---------------------------------------------------------------------
    // J14：入站回复的引用链匹配
    // ---------------------------------------------------------------------

    /**
     * 按 Message-ID 命中已受理/结果未知的发信作业（回复归属的强证据）。
     *
     * <p>只认 ACCEPTED/UNKNOWN：QUEUED/FAILED/BLOCKED 的作业不可能真的到达对方邮箱，
     * 把它们算成「回复来源」会污染回复率。比较前两侧都去掉 Message-ID 的尖括号，
     * 否则「带括号入库、去括号比对」会永远命中不了。
     */
    @Select("""
            <script>
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId} AND status IN ('ACCEPTED', 'UNKNOWN')
               AND lower(btrim(message_id, '&lt;&gt;')) IN
               <foreach collection="messageIds" item="messageId" open="(" separator="," close=")">
                 lower(#{messageId})
               </foreach>
             ORDER BY created_at DESC
            </script>
            """)
    List<EmailSendJob> findByMessageIds(@Param("ownerId") long ownerId,
                                        @Param("messageIds") List<String> messageIds);

    /** 主题 + 收件人相同的候选发信（仅用于判定「歧义」，不构成匹配证据）。 */
    @Select("""
            SELECT * FROM email_send_jobs
             WHERE owner_id = #{ownerId} AND status IN ('ACCEPTED', 'UNKNOWN')
               AND lower(subject) = lower(#{subject})
               AND lower(to_email) = lower(#{toEmail})
             ORDER BY created_at DESC
             LIMIT 5
            """)
    List<EmailSendJob> findReplyCandidatesBySubject(@Param("ownerId") long ownerId,
                                                    @Param("subject") String subject,
                                                    @Param("toEmail") String toEmail);
}
