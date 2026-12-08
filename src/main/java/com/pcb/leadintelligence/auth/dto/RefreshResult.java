package com.pcb.leadintelligence.auth.dto;

/**
 * 刷新成功的响应数据，对应契约 {@code components.schemas.RefreshResult}。
 *
 * <p>刻意**不返回 user**：刷新只负责续期令牌，用户资料由 {@code GET /auth/me} 提供。
 * 两处都返回 user 会让「资料已改但本地缓存没更新」变成两个来源不一致的 bug。
 */
public record RefreshResult(String accessToken, long expiresIn) {
}
