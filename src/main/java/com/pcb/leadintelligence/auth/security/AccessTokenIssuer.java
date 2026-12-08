package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 签发 access JWT。
 *
 * <p>claims 对齐 API-CONTRACT.md §2：{@code iss}、{@code aud}、{@code sub}（用户 ID）、
 * {@code sid}（会话 ID）、{@code iat}、{@code exp}、{@code jti}、{@code role}，
 * 外加 {@code oid}（Owner ID，归属判定直接取自令牌，避免每个请求再查一次 users 表）。
 *
 * <p>令牌里**不放邮箱、姓名等资料**：这些属于可变的展示信息，放进令牌会让它随资料修改
 * 立刻过期或出现两个来源不一致；需要资料时走 {@code GET /auth/me}。
 *
 * <p>{@code jti} 用随机 UUID：为将来做「单枚令牌黑名单」预留，M1 只按 {@code sid} 撤销整条会话。
 */
@Component
public class AccessTokenIssuer {

    public static final String CLAIM_SESSION_ID = "sid";
    public static final String CLAIM_OWNER_ID = "oid";
    public static final String CLAIM_ROLE = "role";

    private final JwtEncoder encoder;

    private final AuthProperties properties;

    public AccessTokenIssuer(JwtEncoder encoder, AuthProperties properties) {
        this.encoder = encoder;
        this.properties = properties;
    }

    public IssuedToken issue(Long userId, Long ownerId, String sessionId, String role) {
        Instant issuedAt = Instant.now();
        Duration ttl = properties.getAccessToken().getTtl();
        Instant expiresAt = issuedAt.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.getIssuer())
                .audience(List.of(properties.getAudience()))
                .subject(String.valueOf(userId))
                .id(UUID.randomUUID().toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim(CLAIM_SESSION_ID, sessionId)
                .claim(CLAIM_OWNER_ID, ownerId)
                .claim(CLAIM_ROLE, role)
                .build();
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(claims));
        return new IssuedToken(jwt.getTokenValue(), ttl.toSeconds());
    }

    /**
     * @param value     JWT 字符串
     * @param expiresIn 有效秒数，与契约 {@code LoginResult.expiresIn} / {@code RefreshResult.expiresIn} 对应
     */
    public record IssuedToken(String value, long expiresIn) {
    }
}
