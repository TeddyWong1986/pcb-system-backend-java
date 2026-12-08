package com.pcb.leadintelligence.auth.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * 认证会话（表 {@code auth_sessions}）。
 *
 * <p>access JWT 的 {@code sid} 指向本表主键；{@code GET /auth/me} 与资源服务器都会核对会话
 * 是否仍为 {@code active}，因此「撤销」是即时生效的，而不是等令牌自然过期。
 *
 * <p>refresh 原文只在浏览器 cookie 中，这里只有 {@code refresh_digest}（SHA-256 十六进制）。
 * 轮换时当前摘要落到 {@code previous_digest} 并记录 {@code previous_expires_at}：
 * 窗口内再次出现旧值算并发撞车（401），窗口外算重放（撤销整个会话）。
 */
@TableName("auth_sessions")
public class AuthSession {

    public static final String STATE_ACTIVE = "active";
    public static final String STATE_REVOKED = "revoked";
    public static final String STATE_EXPIRED = "expired";

    public static final String REVOKED_LOGOUT = "logout";
    public static final String REVOKED_REPLAY = "refresh_replay";
    public static final String REVOKED_EXPIRED = "expired";
    public static final String REVOKED_DISABLED = "account_disabled";
    public static final String REVOKED_PASSWORD_RESET = "password_reset";

    @TableId(type = IdType.INPUT)
    private String id;

    private Long userId;

    private Long ownerId;

    private String refreshDigest;

    private String previousDigest;

    private OffsetDateTime previousExpiresAt;

    private String state;

    private OffsetDateTime issuedAt;

    private OffsetDateTime lastRefreshedAt;

    private OffsetDateTime idleExpiresAt;

    private OffsetDateTime absoluteExpiresAt;

    private OffsetDateTime revokedAt;

    private String revokedReason;

    private String clientIp;

    private String userAgent;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getRefreshDigest() {
        return refreshDigest;
    }

    public void setRefreshDigest(String refreshDigest) {
        this.refreshDigest = refreshDigest;
    }

    public String getPreviousDigest() {
        return previousDigest;
    }

    public void setPreviousDigest(String previousDigest) {
        this.previousDigest = previousDigest;
    }

    public OffsetDateTime getPreviousExpiresAt() {
        return previousExpiresAt;
    }

    public void setPreviousExpiresAt(OffsetDateTime previousExpiresAt) {
        this.previousExpiresAt = previousExpiresAt;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public OffsetDateTime getIssuedAt() {
        return issuedAt;
    }

    public void setIssuedAt(OffsetDateTime issuedAt) {
        this.issuedAt = issuedAt;
    }

    public OffsetDateTime getLastRefreshedAt() {
        return lastRefreshedAt;
    }

    public void setLastRefreshedAt(OffsetDateTime lastRefreshedAt) {
        this.lastRefreshedAt = lastRefreshedAt;
    }

    public OffsetDateTime getIdleExpiresAt() {
        return idleExpiresAt;
    }

    public void setIdleExpiresAt(OffsetDateTime idleExpiresAt) {
        this.idleExpiresAt = idleExpiresAt;
    }

    public OffsetDateTime getAbsoluteExpiresAt() {
        return absoluteExpiresAt;
    }

    public void setAbsoluteExpiresAt(OffsetDateTime absoluteExpiresAt) {
        this.absoluteExpiresAt = absoluteExpiresAt;
    }

    public OffsetDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(OffsetDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }

    public String getRevokedReason() {
        return revokedReason;
    }

    public void setRevokedReason(String revokedReason) {
        this.revokedReason = revokedReason;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public boolean isActive() {
        return STATE_ACTIVE.equals(state);
    }
}
