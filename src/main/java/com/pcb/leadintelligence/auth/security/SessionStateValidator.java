package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * 校验 access 令牌里的 {@code sid} 仍然有效。
 *
 * <p>没有这一步，JWT 就只是「签名正确即放行」——退出登录、运维撤销、账号禁用都只能等令牌
 * 自己过期（最长 10 分钟），契约 §2 明确要求「验证当前 {@code sid} 生效状态」。
 *
 * <p>这里**刻意不做缓存**：撤销后必须立即生效（TEST-PLAN Q-06「退出立即失效」）。
 * 代价是每个已认证请求多一次按主键的查询；等 Q-07 的压测确认它是瓶颈时再引入带主动失效的
 * 缓存，而不是现在用 TTL 换一个「撤销最多延迟 N 秒」的语义漏洞。
 */
@Component
public class SessionStateValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error SESSION_REVOKED =
            new OAuth2Error("invalid_token", "Session is no longer active.", null);

    private final AuthSessionMapper sessionMapper;

    private final AuthProperties properties;

    public SessionStateValidator(AuthSessionMapper sessionMapper, AuthProperties properties) {
        this.sessionMapper = sessionMapper;
        this.properties = properties;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        String sessionId = jwt.getClaimAsString(AccessTokenIssuer.CLAIM_SESSION_ID);
        if (sessionId == null || sessionId.isBlank()) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Token is missing the session claim.", null));
        }
        // 受众与签发者由 NimbusJwtDecoder 的默认校验器负责，这里只补会话状态。
        var session = sessionMapper.selectById(sessionId);
        if (session == null || !session.isActive()) {
            return OAuth2TokenValidatorResult.failure(SESSION_REVOKED);
        }
        if (session.getAbsoluteExpiresAt() != null && session.getAbsoluteExpiresAt().isBefore(
                java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC))) {
            return OAuth2TokenValidatorResult.failure(SESSION_REVOKED);
        }
        String audience = properties.getAudience();
        if (audience != null && !audience.isBlank()
                && (jwt.getAudience() == null || !jwt.getAudience().contains(audience))) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Token audience is not accepted.", null));
        }
        return OAuth2TokenValidatorResult.success();
    }
}
