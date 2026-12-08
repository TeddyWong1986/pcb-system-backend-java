package com.pcb.leadintelligence.auth.dto;

/**
 * 登录成功的响应数据，对应契约 {@code components.schemas.LoginResult}。
 *
 * @param user        用户资料（可安全缓存在浏览器本地存储）
 * @param accessToken 短时 access JWT，前端只放内存
 * @param expiresIn   access 令牌剩余秒数；前端据此提前刷新，避免带着必然过期的令牌发请求
 */
public record LoginResult(AuthUser user, String accessToken, long expiresIn) {
}
