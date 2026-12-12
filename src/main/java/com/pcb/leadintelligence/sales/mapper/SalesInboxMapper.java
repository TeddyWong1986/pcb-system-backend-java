package com.pcb.leadintelligence.sales.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;

/**
 * 销售侧对收件箱的只读/最小写入（J22 的 Inbox → RFQ 入口）。
 *
 * <p>只读取建 RFQ 需要的字段，外加「标记已处理」一条 UPDATE。完整的 IMAP 同步、
 * 线程归并、附件与回复仍属 J14（API-12），本 Mapper 不承担那些职责，
 * 也不去改 {@code email} 模块的 Mapper —— 跨模块只碰数据表，不引用对方类型。
 */
@Mapper
public interface SalesInboxMapper {

    @Select("""
            SELECT id, subject, from_email, received_at, direction, company_id, contact_id, body,
                   handled_at, status
              FROM email_inbox_messages
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    InboxRow find(@Param("ownerId") long ownerId, @Param("id") long id);

    /**
     * 建单后把邮件标记为已处理，并补全公司/联系人归因（已有的不覆盖）。
     *
     * <p>{@code handled_at} 用 {@code COALESCE} 保留首次处理时间：重复建单被 409 挡住，
     * 但人工改过归属时不应重置处理时间。
     */
    @Update("""
            UPDATE email_inbox_messages
               SET company_id = COALESCE(company_id, #{companyId}),
                   contact_id = COALESCE(contact_id, #{contactId}),
                   handled_at = COALESCE(handled_at, now()),
                   handled_note = #{note},
                   status = 'HANDLED'
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    int markHandled(@Param("ownerId") long ownerId,
                    @Param("id") long id,
                    @Param("companyId") Long companyId,
                    @Param("contactId") Long contactId,
                    @Param("note") String note);

    record InboxRow(Long id, String subject, String fromEmail, OffsetDateTime receivedAt,
                    String direction, Long companyId, Long contactId, String body,
                    OffsetDateTime handledAt, String status) {
    }
}
