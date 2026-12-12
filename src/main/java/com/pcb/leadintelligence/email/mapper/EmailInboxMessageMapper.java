package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailInboxMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 收件箱 Mapper（email_inbox_messages，迁移 V11 + V20 + V22）。
 *
 * <p>J13 预检只读未处理回复；J14 增加 IMAP 写入所需的去重判定、分页/统计/详情/线程查询
 * 与已读、已处理、人工关联更新。
 *
 * <p>过滤口径（与前端 Inbox 五档一致）：
 * <ul>
 *   <li>{@code UNHANDLED} = 未处理且 kind=REPLY（自动回复/退信不需要「处理」）；</li>
 *   <li>{@code UNMATCHED} = association=UNMATCHED；</li>
 *   <li>{@code UNREAD} = read_at IS NULL；</li>
 *   <li>{@code SYSTEM} = kind IN (AUTO_REPLY, BOUNCE)；</li>
 *   <li>{@code ALL} = 不限。</li>
 * </ul>
 */
@Mapper
public interface EmailInboxMessageMapper extends BaseMapper<EmailInboxMessage> {

    /** 未处理回复计数（预检检查项 6）。 */
    @Select("""
            SELECT COUNT(*) FROM email_inbox_messages
             WHERE owner_id = #{ownerId} AND status = 'UNHANDLED'
            """)
    long countUnhandled(@Param("ownerId") long ownerId);

    // ---------------------------------------------------------------------
    // J14：重同步幂等与游标
    // ---------------------------------------------------------------------

    /**
     * 去重判定：同一 (account, uidValidity, uid) 或同一 (owner, message_id) 已存在即视为重复。
     *
     * <p>重复读取不得新增行，也不得重复写抑制——调用方在写任何东西之前先查这里。
     */
    @Select("""
            SELECT COUNT(*) FROM email_inbox_messages
             WHERE owner_id = #{ownerId}
               AND ((account_id = #{accountId} AND uid_validity = #{uidValidity} AND uid = #{uid})
                    OR lower(message_id) = lower(#{messageId}))
            """)
    long countExisting(@Param("ownerId") long ownerId,
                       @Param("accountId") long accountId,
                       @Param("uidValidity") long uidValidity,
                       @Param("uid") long uid,
                       @Param("messageId") String messageId);

    // ---------------------------------------------------------------------
    // J14：列表 / 统计 / 详情
    // ---------------------------------------------------------------------

    @Select("""
            <script>
            SELECT m.id, m.account_id, a.account_name, m.from_name, m.from_email, m.to_email,
                   m.company_id, c.company_name, m.contact_id, ct.full_name AS contact_name,
                   m.subject, m.preview, m.body, m.received_at, m.read_at, m.status,
                   m.handled_at, m.handled_note, m.kind, m.association, m.matched_by,
                   m.in_reply_to, m.message_id, m.rfq_id, m.suppressed, m.suppressed_reason
              FROM email_inbox_messages m
              LEFT JOIN email_accounts a ON a.id = m.account_id AND a.owner_id = m.owner_id
              LEFT JOIN companies c ON c.id = m.company_id AND c.owner_id = m.owner_id
              LEFT JOIN contacts ct ON ct.id = m.contact_id AND ct.owner_id = m.owner_id
             WHERE m.owner_id = #{ownerId} AND m.direction = 'INBOUND'
             <if test="filter == 'UNHANDLED'">
               AND m.status = 'UNHANDLED' AND m.kind = 'REPLY'
             </if>
             <if test="filter == 'UNMATCHED'">
               AND m.association = 'UNMATCHED'
             </if>
             <if test="filter == 'UNREAD'">
               AND m.read_at IS NULL
             </if>
             <if test="filter == 'SYSTEM'">
               AND m.kind IN ('AUTO_REPLY', 'BOUNCE')
             </if>
             <if test="keyword != null and keyword != ''">
               AND (m.from_email ILIKE '%' || #{keyword} || '%'
                    OR m.subject ILIKE '%' || #{keyword} || '%'
                    OR m.preview ILIKE '%' || #{keyword} || '%')
             </if>
             ORDER BY m.received_at DESC, m.id DESC
             LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<InboxRow> findPage(@Param("ownerId") long ownerId,
                            @Param("filter") String filter,
                            @Param("keyword") String keyword,
                            @Param("offset") int offset,
                            @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM email_inbox_messages m
             WHERE m.owner_id = #{ownerId} AND m.direction = 'INBOUND'
             <if test="filter == 'UNHANDLED'">
               AND m.status = 'UNHANDLED' AND m.kind = 'REPLY'
             </if>
             <if test="filter == 'UNMATCHED'">
               AND m.association = 'UNMATCHED'
             </if>
             <if test="filter == 'UNREAD'">
               AND m.read_at IS NULL
             </if>
             <if test="filter == 'SYSTEM'">
               AND m.kind IN ('AUTO_REPLY', 'BOUNCE')
             </if>
             <if test="keyword != null and keyword != ''">
               AND (m.from_email ILIKE '%' || #{keyword} || '%'
                    OR m.subject ILIKE '%' || #{keyword} || '%'
                    OR m.preview ILIKE '%' || #{keyword} || '%')
             </if>
            </script>
            """)
    long countPage(@Param("ownerId") long ownerId,
                   @Param("filter") String filter,
                   @Param("keyword") String keyword);

    /** 五档计数（stats 卡；不受列表过滤/关键词影响，口径与前端一致）。 */
    @Select("""
            SELECT COUNT(*) AS all_count,
                   COUNT(*) FILTER (WHERE read_at IS NULL) AS unread,
                   COUNT(*) FILTER (WHERE status = 'UNHANDLED' AND kind = 'REPLY') AS unhandled,
                   COUNT(*) FILTER (WHERE association = 'UNMATCHED') AS unmatched,
                   COUNT(*) FILTER (WHERE kind IN ('AUTO_REPLY', 'BOUNCE')) AS system
              FROM email_inbox_messages
             WHERE owner_id = #{ownerId} AND direction = 'INBOUND'
            """)
    StatsRow stats(@Param("ownerId") long ownerId);

    @Select("""
            SELECT m.id, m.account_id, a.account_name, m.from_name, m.from_email, m.to_email,
                   m.company_id, c.company_name, m.contact_id, ct.full_name AS contact_name,
                   m.subject, m.preview, m.body, m.received_at, m.read_at, m.status,
                   m.handled_at, m.handled_note, m.kind, m.association, m.matched_by,
                   m.in_reply_to, m.message_id, m.rfq_id, m.suppressed, m.suppressed_reason
              FROM email_inbox_messages m
              LEFT JOIN email_accounts a ON a.id = m.account_id AND a.owner_id = m.owner_id
              LEFT JOIN companies c ON c.id = m.company_id AND c.owner_id = m.owner_id
              LEFT JOIN contacts ct ON ct.id = m.contact_id AND ct.owner_id = m.owner_id
             WHERE m.owner_id = #{ownerId} AND m.id = #{id} AND m.direction = 'INBOUND'
            """)
    InboxRow findDetail(@Param("ownerId") long ownerId, @Param("id") long id);

    // ---------------------------------------------------------------------
    // J14：线程（同引用链 或 同公司/联系人近 N 条）
    // ---------------------------------------------------------------------

    /**
     * 入站侧线程：同引用链（本消息的 in_reply_to 命中对方 message_id，或本消息 message_id
     * 命中对方 in_reply_to）或同公司/联系人。参数为空时以哨兵值兜底，避免无名参数类型推断失败。
     */
    @Select("""
            SELECT m.id, m.direction, m.kind, m.subject, m.received_at AS at,
                   m.from_email AS from_addr, m.to_email AS to_addr,
                   CAST(NULL AS varchar) AS smtp_status, FALSE AS bounced, m.body
              FROM email_inbox_messages m
             WHERE m.owner_id = #{ownerId} AND m.id <> #{id}
               AND (lower(btrim(m.message_id, '<>')) = lower(COALESCE(CAST(#{inReplyTo} AS varchar), '~none~'))
                    OR lower(btrim(m.in_reply_to, '<>')) = lower(COALESCE(CAST(#{messageId} AS varchar), '~none~'))
                    OR m.company_id = COALESCE(CAST(#{companyId} AS bigint), -1)
                    OR m.contact_id = COALESCE(CAST(#{contactId} AS bigint), -1))
             ORDER BY m.received_at DESC, m.id DESC
             LIMIT #{limit}
            """)
    List<ThreadRow> findThreadInbound(@Param("ownerId") long ownerId,
                                      @Param("id") long id,
                                      @Param("messageId") String messageId,
                                      @Param("inReplyTo") String inReplyTo,
                                      @Param("companyId") Long companyId,
                                      @Param("contactId") Long contactId,
                                      @Param("limit") int limit);

    /** 出站侧线程：本消息引用的发信作业（in_reply_to 命中 job.message_id）或同公司发信。 */
    @Select("""
            SELECT j.id, 'OUTBOUND' AS direction, CAST(NULL AS varchar) AS kind, j.subject,
                   COALESCE(j.sent_at, j.created_at) AS at,
                   a.email_address AS from_addr, j.to_email AS to_addr,
                   j.status AS smtp_status, FALSE AS bounced, j.body
              FROM email_send_jobs j
              LEFT JOIN email_accounts a ON a.id = j.account_id AND a.owner_id = j.owner_id
             WHERE j.owner_id = #{ownerId}
               AND (lower(btrim(j.message_id, '<>')) = lower(COALESCE(CAST(#{inReplyTo} AS varchar), '~none~'))
                    OR j.company_id = COALESCE(CAST(#{companyId} AS bigint), -1))
             ORDER BY COALESCE(j.sent_at, j.created_at) DESC
             LIMIT #{limit}
            """)
    List<ThreadRow> findThreadOutbound(@Param("ownerId") long ownerId,
                                       @Param("inReplyTo") String inReplyTo,
                                       @Param("companyId") Long companyId,
                                       @Param("limit") int limit);

    // ---------------------------------------------------------------------
    // J14：已读 / 已处理 / 人工关联
    // ---------------------------------------------------------------------

    /** 标记已读（幂等：首次置 now，重复调用不改变首次已读时间）。 */
    @Update("""
            UPDATE email_inbox_messages SET read_at = COALESCE(read_at, now())
             WHERE owner_id = #{ownerId} AND id = #{id} AND direction = 'INBOUND'
            """)
    int markRead(@Param("ownerId") long ownerId, @Param("id") long id);

    /** 已处理 / 重开：handled=true 置 HANDLED 与处理时间；false 回落 UNHANDLED 并清空。 */
    @Update("""
            UPDATE email_inbox_messages
               SET status = #{status},
                   handled_at = CASE WHEN #{handled} THEN now() ELSE NULL END,
                   handled_note = #{note},
                   read_at = CASE WHEN #{handled} THEN COALESCE(read_at, now()) ELSE read_at END
             WHERE owner_id = #{ownerId} AND id = #{id} AND direction = 'INBOUND'
            """)
    int markHandled(@Param("ownerId") long ownerId,
                    @Param("id") long id,
                    @Param("status") String status,
                    @Param("handled") boolean handled,
                    @Param("note") String note);

    /** 人工关联：association=MANUAL、matched_by=manual；不自动置为已处理。 */
    @Update("""
            UPDATE email_inbox_messages
               SET association = 'MANUAL', matched_by = 'manual',
                   company_id = #{companyId}, contact_id = #{contactId}
             WHERE owner_id = #{ownerId} AND id = #{id} AND direction = 'INBOUND'
            """)
    int resolveAssociation(@Param("ownerId") long ownerId,
                            @Param("id") long id,
                            @Param("companyId") long companyId,
                            @Param("contactId") Long contactId);

    // ---------------------------------------------------------------------
    // 投影
    // ---------------------------------------------------------------------

    /** 列表/详情行（带账号、公司、联系人名称）。 */
    record InboxRow(Long id, Long accountId, String accountName, String fromName, String fromEmail,
                    String toEmail, Long companyId, String companyName, Long contactId,
                    String contactName, String subject, String preview, String body,
                    OffsetDateTime receivedAt, OffsetDateTime readAt, String status,
                    OffsetDateTime handledAt, String handledNote, String kind, String association,
                    String matchedBy, String inReplyTo, String messageId, Long rfqId,
                    Boolean suppressed, String suppressedReason) {
    }

    /** 五档计数投影。 */
    record StatsRow(long allCount, long unread, long unhandled, long unmatched, long system) {
    }

    /** 线程行（入站与出站共用）。 */
    record ThreadRow(long id, String direction, String kind, String subject, OffsetDateTime at,
                     String fromAddr, String toAddr, String smtpStatus, boolean bounced,
                     String body) {
    }
}
