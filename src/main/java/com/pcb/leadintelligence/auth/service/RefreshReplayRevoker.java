package com.pcb.leadintelligence.auth.service;

import com.pcb.leadintelligence.auth.domain.AuthRefreshHistory;
import com.pcb.leadintelligence.auth.domain.AuthSession;
import com.pcb.leadintelligence.auth.mapper.AuthRefreshHistoryMapper;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 重放检测的落库动作。
 *
 * <p>单独成一个 bean 而不是 {@link AuthSessionService} 的私有方法：Spring 的事务注解基于代理，
 * **同类内部调用不经过代理**，{@code REQUIRES_NEW} 会静默失效——撤销动作会跟着调用方抛出的
 * 401 一起回滚，表现就是「日志说撤销了，实际会话还活着」。
 *
 * <p>为什么必须独立事务：调用方在检测到重放后要抛异常让本次请求失败（且不留下半截写入），
 * 而「作废整条会话」是必须落地的安全动作，不能被那次回滚带走。
 */
@Service
public class RefreshReplayRevoker {

    private static final Logger log = LoggerFactory.getLogger(RefreshReplayRevoker.class);

    private final AuthRefreshHistoryMapper historyMapper;

    private final AuthSessionMapper sessionMapper;

    public RefreshReplayRevoker(AuthRefreshHistoryMapper historyMapper, AuthSessionMapper sessionMapper) {
        this.historyMapper = historyMapper;
        this.sessionMapper = sessionMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeSessionOwning(String digest) {
        AuthRefreshHistory history = historyMapper.selectById(digest);
        if (history == null) {
            return;
        }
        log.warn("检测到已用过的 refresh 摘要重放，撤销会话 sessionId={}", history.getSessionId());
        sessionMapper.revoke(history.getSessionId(), AuthSession.REVOKED_REPLAY,
                OffsetDateTime.now(ZoneOffset.UTC));
    }

    /**
     * 按会话 ID 撤销，同样走独立事务。
     *
     * <p>调用方紧接着要抛 401，如果用同一个事务，撤销会跟着回滚——「窗口外重放」和
     * 「账号已禁用」这两条分支都会变成「日志里撤销了，实际会话还活着」。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeSession(String sessionId, String reason) {
        int revoked = sessionMapper.revoke(sessionId, reason, OffsetDateTime.now(ZoneOffset.UTC));
        if (revoked == 0) {
            log.debug("会话已不存在或已撤销 sessionId={} reason={}", sessionId, reason);
        }
    }
}
