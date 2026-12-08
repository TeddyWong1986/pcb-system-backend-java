package com.pcb.leadintelligence.auth.service;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import com.pcb.leadintelligence.auth.domain.AuthSession;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthRefreshHistoryMapper;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.auth.security.AccessTokenIssuer;
import com.pcb.leadintelligence.auth.security.RefreshTokenCodec;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * 会话用例：建立、轮换、撤销。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>refresh 原文只出现在返回值里（由控制器写进 cookie），数据库只有摘要；</li>
 *   <li>轮换是单条带条件的 UPDATE，由数据库行锁裁决并发，绝不「先查后写」；</li>
 *   <li>任何「用过的旧摘要再次出现」都撤销整条会话链，而不是只拒绝这一次请求。</li>
 * </ol>
 *
 * <p>事务边界：轮换必须在**一个**事务里完成「校验 + 换摘要 + 留档旧值」，
 * 否则中途失败会留下「新摘要已生效但旧值没留档」的缝隙，正好让重放检测失效。
 */
@Service
public class AuthSessionService {

    private static final Logger log = LoggerFactory.getLogger(AuthSessionService.class);

    private final AuthSessionMapper sessionMapper;

    private final AuthRefreshHistoryMapper historyMapper;

    private final OwnerAccountMapper accountMapper;

    private final RefreshTokenCodec tokenCodec;

    private final AccessTokenIssuer tokenIssuer;

    private final AuthProperties properties;

    private final RefreshReplayRevoker replayRevoker;

    public AuthSessionService(AuthSessionMapper sessionMapper,
                              AuthRefreshHistoryMapper historyMapper,
                              OwnerAccountMapper accountMapper,
                              RefreshTokenCodec tokenCodec,
                              AccessTokenIssuer tokenIssuer,
                              AuthProperties properties,
                              RefreshReplayRevoker replayRevoker) {
        this.sessionMapper = sessionMapper;
        this.historyMapper = historyMapper;
        this.accountMapper = accountMapper;
        this.tokenCodec = tokenCodec;
        this.tokenIssuer = tokenIssuer;
        this.properties = properties;
        this.replayRevoker = replayRevoker;
    }

    /** 登录成功后的完整凭据：access 令牌 + 需要写进 cookie 的 refresh 原文与有效期。 */
    public record IssuedSession(String accessToken, long expiresIn, String refreshToken,
                                java.time.Duration refreshMaxAge) {
    }

    /**
     * 建立新会话。每次登录都开一条新会话，不复用旧会话：
     * 这样「在 A 设备退出」不会把 B 设备一起踢掉，撤销粒度也更准确。
     */
    @Transactional
    public IssuedSession start(OwnerAccount account, String clientIp, String userAgent) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        String refreshToken = tokenCodec.newToken();

        AuthSession session = new AuthSession();
        session.setId(sessionId);
        session.setUserId(account.getId());
        session.setOwnerId(account.getOwnerId());
        session.setRefreshDigest(tokenCodec.digest(refreshToken));
        session.setState(AuthSession.STATE_ACTIVE);
        session.setIssuedAt(now);
        session.setLastRefreshedAt(now);
        session.setIdleExpiresAt(now.plus(properties.getRefresh().getIdleTtl()));
        session.setAbsoluteExpiresAt(now.plus(properties.getRefresh().getAbsoluteTtl()));
        session.setClientIp(truncate(clientIp, 64));
        session.setUserAgent(truncate(userAgent, 256));
        sessionMapper.insert(session);

        AccessTokenIssuer.IssuedToken accessToken =
                tokenIssuer.issue(account.getId(), account.getOwnerId(), sessionId, account.getRole());
        log.info("已建立认证会话 userId={} sessionId={}", account.getId(), sessionId);
        return new IssuedSession(accessToken.value(), accessToken.expiresIn(), refreshToken,
                properties.getRefresh().getIdleTtl());
    }

    /**
     * 用 refresh 原文换一枚新的 access 令牌，同时轮换 refresh。
     *
     * <p>四种结局：
     * <ul>
     *   <li>摘要等于当前值 → 正常轮换；</li>
     *   <li>摘要等于「上一枚」且在容忍窗口内 → 判定为多标签页并发撞车，**拒绝但不动会话**
     *       （前端会拿最新那枚重试）；</li>
     *   <li>摘要命中历史留档或在窗口外命中上一枚 → 判定为重放，撤销整条会话；</li>
     *   <li>查不到 → 401，不泄露「是过期了还是伪造的」。</li>
     * </ul>
     */
    @Transactional
    public IssuedSession refresh(String refreshToken, String clientIp, String userAgent) {
        String digest = tokenCodec.digest(refreshToken);
        // 分两次查而不是「当前值 OR 上一枚」：后者在极端情况下（A 会话的上一枚恰好等于
        // B 会话的当前值）会查出两行，selectOne 直接抛异常，把一个 401 变成 500。
        AuthSession session = sessionMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuthSession>()
                        .eq(AuthSession::getRefreshDigest, digest));
        if (session == null) {
            session = sessionMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuthSession>()
                            .eq(AuthSession::getPreviousDigest, digest));
        }

        if (session == null) {
            if (historyMapper.selectById(digest) != null) {
                // 命中留档：这枚令牌早就被换掉了，现在又出现 = 有人拿到了旧值。
                revokeByHistory(digest);
            }
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid.");
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (!session.isActive() || session.getAbsoluteExpiresAt().isBefore(now)
                || session.getIdleExpiresAt().isBefore(now)) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid.");
        }

        boolean isPrevious = digest.equals(session.getPreviousDigest());
        if (isPrevious) {
            boolean withinWindow = session.getPreviousExpiresAt() != null
                    && session.getPreviousExpiresAt().isAfter(now);
            if (!withinWindow) {
                log.warn("检测到 refresh 重放（超出容忍窗口），撤销会话 sessionId={}", session.getId());
                // 走独立事务：下面这行抛出的 401 会回滚当前事务，撤销动作不能被一起带走。
                replayRevoker.revokeSession(session.getId(), AuthSession.REVOKED_REPLAY);
                throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid.");
            }
            // 并发撞车：不撤销、不轮换，让前端用最新令牌重试。
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Concurrent refresh detected; retry with the latest token.");
        }

        OwnerAccount account = accountMapper.selectById(session.getUserId());
        if (account == null || !account.isActive()) {
            replayRevoker.revokeSession(session.getId(), AuthSession.REVOKED_DISABLED);
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid.");
        }

        String newToken = tokenCodec.newToken();
        OffsetDateTime idleExpiresAt = now.plus(properties.getRefresh().getIdleTtl());
        int rotated = sessionMapper.rotate(session.getId(), digest, tokenCodec.digest(newToken),
                now.plus(properties.getRefresh().getRaceWindow()), idleExpiresAt, now);
        if (rotated == 0) {
            // 另一个并发请求赢了：本请求的令牌此刻已经是「上一枚」，按撞车处理。
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Concurrent refresh detected; retry with the latest token.");
        }
        historyMapper.record(digest, session.getId(), now);

        AccessTokenIssuer.IssuedToken accessToken =
                tokenIssuer.issue(account.getId(), account.getOwnerId(), session.getId(), account.getRole());
        return new IssuedSession(accessToken.value(), accessToken.expiresIn(), newToken,
                properties.getRefresh().getIdleTtl());
    }

    /** 退出：按会话撤销并清 cookie；重复退出不报错（契约要求可安全重放）。 */
    @Transactional
    public void revokeCurrent(String sessionId, String reason) {
        if (sessionId == null) {
            return;
        }
        int revoked = sessionMapper.revoke(sessionId, reason, OffsetDateTime.now(ZoneOffset.UTC));
        if (revoked == 0) {
            log.debug("会话已不存在或已撤销，退出请求按幂等处理 sessionId={}", sessionId);
        }
    }

    /** 用 refresh 原文定位并撤销会话（退出时前端可能已经没有 access 令牌）。 */
    @Transactional
    public void revokeByRefreshToken(String refreshToken, String reason) {
        String digest = tokenCodec.digest(refreshToken);
        AuthSession session = sessionMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuthSession>()
                        .eq(AuthSession::getRefreshDigest, digest));
        if (session != null) {
            revokeCurrent(session.getId(), reason);
        }
    }

    /**
     * 重放检测命中留档时撤销会话。
     *
     * <p>实际撤销动作在 {@link RefreshReplayRevoker} 里用独立事务完成：本方法抛出 401 会让
     * 当前事务回滚，撤销动作不能被一起带走。
     */
    public void revokeByHistory(String digest) {
        replayRevoker.revokeSessionOwning(digest);
    }

    /** 会话是否仍然有效（供 {@code /auth/me} 之外的内部检查使用）。 */
    public boolean isActive(String sessionId) {
        AuthSession session = sessionMapper.selectById(sessionId);
        return session != null && session.isActive();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
