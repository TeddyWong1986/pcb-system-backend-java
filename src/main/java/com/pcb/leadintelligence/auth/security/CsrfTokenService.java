package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * 生成与读取 CSRF 令牌（双提交模式）。
 *
 * <p>令牌是 32 字节随机数的 Base64URL 编码，**不带服务端状态**：值同时出现在
 * {@code pcb_csrf} cookie（可被 JS 读）与响应体里，前端把它复制到 {@code X-CSRF-Token} 头，
 * 服务端只比对「头 == cookie」。
 *
 * <p>为什么不绑定会话再存服务端：匿名用户在登录前就要拿到令牌，此时还没有会话可绑；
 * 而双提交在「攻击者读不到目标站点的 cookie」这一前提下已经足够——他能让浏览器自动带上
 * cookie，但读不到它的值，就填不出请求头。
 */
@Component
public class CsrfTokenService {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    private final AuthProperties properties;

    private final AuthCookieWriter cookieWriter;

    public CsrfTokenService(AuthProperties properties, AuthCookieWriter cookieWriter) {
        this.properties = properties;
        this.cookieWriter = cookieWriter;
    }

    /**
     * 复用请求里已有的令牌，没有则新发一枚。
     *
     * <p>复用而不是每次都换：多标签页会各自调用 {@code /auth/csrf}，每次都换会让先加载的页面
     * 拿着已被覆盖的令牌，随后所有写操作都 401。
     */
    public String ensureToken(HttpServletRequest request) {
        Optional<String> existing = cookieWriter.readCsrf(request);
        return existing.orElseGet(this::newToken);
    }

    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public java.time.Duration tokenTtl() {
        return properties.getCsrf().getTokenTtl();
    }
}
