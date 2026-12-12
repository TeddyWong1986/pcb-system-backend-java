package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 邮箱账号 Mapper（email_accounts，迁移 V11）。
 *
 * <p>所有读写都带 {@code owner_id} 限定；口令不在此表（见 credential_vault）。
 */
@Mapper
public interface EmailAccountMapper extends BaseMapper<EmailAccount> {

    @Insert("""
            INSERT INTO email_accounts
                (id, owner_id, account_name, email_address, sender_name, auth_type,
                 smtp_host, smtp_port, smtp_security, smtp_username,
                 imap_host, imap_port, imap_security, imap_username,
                 daily_limit, enabled, created_at, updated_at)
            VALUES
                (#{account.id}, #{account.ownerId}, #{account.accountName}, #{account.emailAddress},
                 #{account.senderName}, #{account.authType},
                 #{account.smtpHost}, #{account.smtpPort}, #{account.smtpSecurity}, #{account.smtpUsername},
                 #{account.imapHost}, #{account.imapPort}, #{account.imapSecurity}, #{account.imapUsername},
                 #{account.dailyLimit}, TRUE, now(), now())
            """)
    int insert(@Param("account") EmailAccount account);

    /** 部分更新：只 SET 非空字段（服务层组装好 EmailAccount 承载更新值）。 */
    @Update("""
            UPDATE email_accounts SET
                account_name   = COALESCE(#{account.accountName}, account_name),
                email_address  = COALESCE(#{account.emailAddress}, email_address),
                sender_name    = COALESCE(#{account.senderName}, sender_name),
                auth_type      = COALESCE(#{account.authType}, auth_type),
                smtp_host      = COALESCE(#{account.smtpHost}, smtp_host),
                smtp_port      = COALESCE(#{account.smtpPort}, smtp_port),
                smtp_security  = COALESCE(#{account.smtpSecurity}, smtp_security),
                smtp_username  = COALESCE(#{account.smtpUsername}, smtp_username),
                imap_host      = COALESCE(#{account.imapHost}, imap_host),
                imap_port      = COALESCE(#{account.imapPort}, imap_port),
                imap_security  = COALESCE(#{account.imapSecurity}, imap_security),
                imap_username  = COALESCE(#{account.imapUsername}, imap_username),
                daily_limit    = COALESCE(#{account.dailyLimit}, daily_limit),
                enabled        = COALESCE(#{account.enabled}, enabled),
                updated_at     = now()
             WHERE id = #{account.id} AND owner_id = #{account.ownerId}
            """)
    int update(@Param("account") EmailAccount account);

    @Select("""
            SELECT * FROM email_accounts
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailAccount findById(@Param("ownerId") long ownerId, @Param("id") long id);

    @Select("""
            SELECT * FROM email_accounts
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<EmailAccount> findPage(@Param("ownerId") long ownerId,
                                @Param("limit") int limit,
                                @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM email_accounts WHERE owner_id = #{ownerId}")
    long count(@Param("ownerId") long ownerId);

    /** 逐协议试连结果落库（SMTP/IMAP 分开，互不覆盖）。 */
    @Update("""
            UPDATE email_accounts SET
                ${column} = #{status}, ${messageColumn} = #{message}, last_test_at = now(),
                updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateTestResult(@Param("ownerId") long ownerId,
                         @Param("id") long id,
                         @Param("column") String column,
                         @Param("messageColumn") String messageColumn,
                         @Param("status") String status,
                         @Param("message") String message);

    @Update("""
            UPDATE email_accounts SET enabled = #{enabled}, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateEnabled(@Param("ownerId") long ownerId,
                       @Param("id") long id,
                       @Param("enabled") boolean enabled);

    @Delete("DELETE FROM email_accounts WHERE id = #{id} AND owner_id = #{ownerId}")
    int delete(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 今日已发数量（每日限额检查；按服务器本地日期截断）。 */
    @Select("""
            SELECT COUNT(*) FROM email_send_jobs
             WHERE account_id = #{accountId} AND owner_id = #{ownerId}
               AND status = 'ACCEPTED'
               AND created_at >= date_trunc('day', now())
            """)
    long countAcceptedToday(@Param("ownerId") long ownerId, @Param("accountId") long accountId);

    /** 作业入队时递增 queued 计数。 */
    @Update("""
            UPDATE email_accounts SET queued = queued + 1, updated_at = now()
             WHERE id = #{accountId} AND owner_id = #{ownerId}
            """)
    int incrementQueued(@Param("ownerId") long ownerId, @Param("accountId") long accountId);

    /** 作业被接受后维护 sent_today / queued。 */
    @Update("""
            UPDATE email_accounts SET sent_today = sent_today + 1,
                queued = GREATEST(queued - 1, 0), updated_at = now()
             WHERE id = #{accountId} AND owner_id = #{ownerId}
            """)
    int markAccepted(@Param("ownerId") long ownerId, @Param("accountId") long accountId);

    @Update("""
            UPDATE email_accounts SET queued = GREATEST(queued - 1, 0), updated_at = now()
             WHERE id = #{accountId} AND owner_id = #{ownerId}
            """)
    int decrementQueued(@Param("ownerId") long ownerId, @Param("accountId") long accountId);

    /** 禁用账号时统计 QUEUED 作业（返回暂停清单）。 */
    @Select("""
            SELECT id, subject, to_email FROM email_send_jobs
             WHERE account_id = #{accountId} AND owner_id = #{ownerId} AND status = 'QUEUED'
             ORDER BY created_at
            """)
    List<PausedJobRef> findQueuedJobs(@Param("ownerId") long ownerId,
                                      @Param("accountId") long accountId);

    /** 暂停清单条目（账号禁用时展示哪些作业被暂停）。 */
    record PausedJobRef(long id, String subject, String toEmail) {
    }

    /** 删除守卫：该账号下任意状态作业均阻止删除（FK RESTRICT 且保留发送历史）。 */
    @Select("""
            SELECT id FROM email_send_jobs
             WHERE account_id = #{accountId} AND owner_id = #{ownerId}
             LIMIT 1
            """)
    List<Long> findAnyJob(@Param("ownerId") long ownerId, @Param("accountId") long accountId);

    // ---------------------------------------------------------------------
    // J14：IMAP 同步
    // ---------------------------------------------------------------------

    /** 启用的 IMAP 账号（未配置 imap_host 的账号不参与收件同步）。 */
    @Select("""
            SELECT * FROM email_accounts
             WHERE owner_id = #{ownerId} AND enabled = TRUE
               AND imap_host IS NOT NULL AND imap_host <> ''
             ORDER BY created_at
            """)
    List<EmailAccount> findImapEnabled(@Param("ownerId") long ownerId);

    /** 同步成功后回填账号的最后同步时间（列表页/账号卡片展示）。 */
    @Update("""
            UPDATE email_accounts SET last_sync_at = now(), updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int touchLastSync(@Param("ownerId") long ownerId, @Param("id") long id);
}
