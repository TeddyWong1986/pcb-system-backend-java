package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 认证 cookie 的读写。
 *
 * <p>属性集中在 {@link AuthProperties.Cookies} 而不是散落在各控制器：契约要求 refresh cookie
 * 为 {@code HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth} 且**不设 Domain**（D-M1-27）。
 * 漏掉 {@code HttpOnly} 会让 XSS 直接偷走 refresh；漏掉 {@code Path} 限制会让它出现在所有
 * API 请求上；设了 {@code Domain} 会让同域下的其他子站也能收到它。
 *
 * <p>用 {@link ResponseCookie} 而不是 {@code Cookie}：Servlet 的 {@code Cookie} 没有
 * {@code SameSite} 属性，只能手工拼 {@code Set-Cookie} 头，拼错一次就是静默失效。
 */
@Component
public class AuthCookieWriter {

    private final AuthProperties properties;

    public AuthCookieWriter(AuthProperties properties) {
        this.properties = properties;
    }

    public void writeRefresh(HttpServletResponse response, String token, Duration maxAge) {
        AuthProperties.Cookies cookies = properties.getCookies();
        ResponseCookie cookie = base(properties.getRefresh().getCookieName(), cookies)
                .value(token)
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /** 清除 refresh cookie：值为空、Max-Age=0，其余属性必须与写入时一致才能覆盖掉。 */
    public void clearRefresh(HttpServletResponse response) {
        AuthProperties.Cookies cookies = properties.getCookies();
        ResponseCookie cookie = base(properties.getRefresh().getCookieName(), cookies)
                .value("")
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void writeCsrf(HttpServletResponse response, String token, Duration maxAge) {
        AuthProperties.Cookies cookies = properties.getCookies();
        // CSRF cookie 必须能被 JS 读到（前端要把它放进请求头），所以这里不加 HttpOnly。
        ResponseCookie cookie = base(properties.getCsrf().getCookieName(), cookies)
                .value(token)
                .httpOnly(false)
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearCsrf(HttpServletResponse response) {
        AuthProperties.Cookies cookies = properties.getCookies();
        ResponseCookie cookie = base(properties.getCsrf().getCookieName(), cookies)
                .value("")
                .httpOnly(false)
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public Optional<String> readRefresh(HttpServletRequest request) {
        return read(request, properties.getRefresh().getCookieName());
    }

    public Optional<String> readCsrf(HttpServletRequest request) {
        return read(request, properties.getCsrf().getCookieName());
    }

    private static Optional<String> read(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isEmpty()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String name, AuthProperties.Cookies cookies) {
        return ResponseCookie.from(name, "")
                .httpOnly(true)
                .secure(cookies.isSecure())
                .sameSite(cookies.getSameSite())
                .path(cookies.getPath());
    }
}
