package com.pcb.leadintelligence.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.auth.domain.AuthRefreshHistory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;

/**
 * {@code auth_refresh_history} 表访问。
 *
 * <p>写入用 {@code ON CONFLICT DO NOTHING}：并发刷新时两个请求可能同时想把同一枚旧摘要留档，
 * 这里让后到的那个静默成功，真正的冲突由会话表的原子轮换去判定。
 */
@Mapper
public interface AuthRefreshHistoryMapper extends BaseMapper<AuthRefreshHistory> {

    @Insert("""
            INSERT INTO auth_refresh_history (digest, session_id, used_at)
            VALUES (#{digest}, #{sessionId}, #{usedAt})
            ON CONFLICT (digest) DO NOTHING
            """)
    int record(@Param("digest") String digest,
               @Param("sessionId") String sessionId,
               @Param("usedAt") OffsetDateTime usedAt);
}
