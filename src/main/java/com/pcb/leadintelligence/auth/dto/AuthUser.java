package com.pcb.leadintelligence.auth.dto;

import com.pcb.leadintelligence.auth.domain.OwnerAccount;

/**
 * 认证用户资料，对应契约 {@code components.schemas.AuthUser}。
 *
 * <p>只有三个字段，且**不含任何令牌**：令牌放在 {@link LoginResult} 的兄弟字段里，
 * 这样前端把 {@code user} 缓存到本地存储时不可能顺手把 access 令牌一起写进去
 * （API-CONTRACT.md §2 要求令牌只存在于内存）。
 */
public record AuthUser(String email, String displayName, String role) {

    public static AuthUser of(OwnerAccount account) {
        return new AuthUser(account.getEmail(), account.getDisplayName(), account.getRole());
    }
}
