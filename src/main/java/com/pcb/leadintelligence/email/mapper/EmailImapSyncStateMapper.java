package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailImapSyncState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * IMAP 游标 Mapper（email_imap_sync_state，迁移 V22）。
 *
 * <p>所有读写都带 {@code owner_id} 限定；游标推进只由同步服务调用。
 */
@Mapper
public interface EmailImapSyncStateMapper extends BaseMapper<EmailImapSyncState> {

    @Select("""
            SELECT * FROM email_imap_sync_state
             WHERE owner_id = #{ownerId} AND account_id = #{accountId} AND folder = #{folder}
            """)
    EmailImapSyncState find(@Param("ownerId") long ownerId,
                            @Param("accountId") long accountId,
                            @Param("folder") String folder);

    /** 推进游标：UIDVALIDITY + 已处理的最大 UID + 同步时间。 */
    @Update("""
            UPDATE email_imap_sync_state
               SET uid_validity = #{uidValidity}, last_uid = #{lastUid},
                   last_synced_at = now(), updated_at = now()
             WHERE owner_id = #{ownerId} AND account_id = #{accountId} AND folder = #{folder}
            """)
    int advance(@Param("ownerId") long ownerId,
                @Param("accountId") long accountId,
                @Param("folder") String folder,
                @Param("uidValidity") long uidValidity,
                @Param("lastUid") long lastUid);
}
