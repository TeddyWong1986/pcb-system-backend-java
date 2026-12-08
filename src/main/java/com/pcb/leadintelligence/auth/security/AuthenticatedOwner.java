package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.BusinessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * 从认证主体解析 Owner 归属。
 *
 * <p>归属 ID **只从令牌的 {@code oid} 声明取**，从不从请求参数、请求体或路径里取：
 * 后者等于把「我是谁」交给客户端声明。服务层拿到的 ownerId 因此天然可信，
 * 每个查询只需再带上 {@code WHERE owner_id = ?} 就够了。
 *
 * <p>取不到时抛 401 而不是 500：这属于「令牌不完整」，不是服务端故障。
 */
@Component
public class AuthenticatedOwner {

    public Long requireOwnerId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Authentication required.");
        }
        if (!(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Authentication required.");
        }
        Object ownerId = jwt.getClaim(AccessTokenIssuer.CLAIM_OWNER_ID);
        if (ownerId == null) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Token is missing the owner claim.");
        }
        if (ownerId instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(ownerId));
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Token is missing the owner claim.");
        }
    }

    public Long requireUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Authentication required.");
        }
        return Long.valueOf(jwt.getSubject());
    }

    public String requireSessionId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Authentication required.");
        }
        String sessionId = jwt.getClaimAsString(AccessTokenIssuer.CLAIM_SESSION_ID);
        if (sessionId == null) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Token is missing the session claim.");
        }
        return sessionId;
    }
}
