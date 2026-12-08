package com.pcb.leadintelligence.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.auth.domain.AuthSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;

/**
 * {@code auth_sessions} 表访问。
 *
 * <p>刷新轮换必须是**单条带条件的 UPDATE**：先读后写会让两个并发刷新都通过校验，
 * 各自签发一枚新 refresh，等于把「一次性」变成「可用两次」。这里把「旧摘要仍然匹配」写进
 * {@code WHERE}，由数据库的行锁保证只有一个请求能把 {@code refresh_digest} 换掉。
 */
@Mapper
public interface AuthSessionMapper extends BaseMapper<AuthSession> {

    /**
     * 原子轮换：仅当当前摘要仍是 {@code expectedDigest} 且会话 active、未过期时，
     * 把它换成 {@code newDigest}，同时把旧值降级为 {@code previousDigest}。
     *
     * @return 1 表示本次请求赢得了轮换；0 表示已被并发请求抢先或会话状态已变
     */
    @Update("""
            UPDATE auth_sessions
               SET previous_digest = refresh_digest,
                   previous_expires_at = #{previousExpiresAt},
                   refresh_digest = #{newDigest},
                   last_refreshed_at = #{now},
                   idle_expires_at = #{idleExpiresAt}
             WHERE id = #{sessionId}
               AND state = 'active'
               AND refresh_digest = #{expectedDigest}
               AND absolute_expires_at > #{now}
               AND idle_expires_at > #{now}
            """)
    int rotate(@Param("sessionId") String sessionId,
               @Param("expectedDigest") String expectedDigest,
               @Param("newDigest") String newDigest,
               @Param("previousExpiresAt") OffsetDateTime previousExpiresAt,
               @Param("idleExpiresAt") OffsetDateTime idleExpiresAt,
               @Param("now") OffsetDateTime now);

    /**
     * 撤销会话；已撤销的保持原撤销时间与原因，保证「重复退出可安全重放」不会覆盖首次证据。
     */
    @Update("""
            UPDATE auth_sessions
               SET state = 'revoked',
                   revoked_at = #{now},
                   revoked_reason = #{reason}
             WHERE id = #{sessionId}
               AND state = 'active'
            """)
    int revoke(@Param("sessionId") String sessionId,
               @Param("reason") String reason,
               @Param("now") OffsetDateTime now);

    /** 同一用户的其他会话（重置密码 / 禁用账号时全量撤销）。 */
    @Update("""
            UPDATE auth_sessions
               SET state = 'revoked',
                   revoked_at = #{now},
                   revoked_reason = #{reason}
             WHERE user_id = #{userId}
               AND state = 'active'
            """)
    int revokeAllForUser(@Param("userId") Long userId,
                         @Param("reason") String reason,
                         @Param("now") OffsetDateTime now);
}
