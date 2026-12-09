package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailInboxMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 收件箱 Mapper（email_inbox_messages，迁移 V11）。
 *
 * <p>J13 预检只读（未处理回复）；写入由 J14 的 IMAP 同步交付。
 */
@Mapper
public interface EmailInboxMessageMapper extends BaseMapper<EmailInboxMessage> {

    /** 未处理回复计数（预检检查项 6）。 */
    @Select("""
            SELECT COUNT(*) FROM email_inbox_messages
             WHERE owner_id = #{ownerId} AND status = 'UNHANDLED'
            """)
    long countUnhandled(@Param("ownerId") long ownerId);
}
