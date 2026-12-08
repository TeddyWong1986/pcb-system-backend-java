package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.SecurityErrorWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 双提交 CSRF 校验，只作用于**靠 cookie 认证的写操作**：登录、刷新、退出。
 *
 * <p>为什么这三个端点需要 CSRF 保护，而其他业务写操作不需要：其余接口用 Bearer 令牌鉴权，
 * 浏览器不会自动带上别人的令牌，跨站页面发不出有效请求；而这三个端点认的是 refresh cookie，
 * 浏览器**会**自动带上，所以必须额外证明「请求来自本站页面」。
 *
 * <p>两层校验缺一不可：
 * <ul>
 *   <li>{@code Origin} 与请求的 Host 同源（或命中配置的允许列表）——挡住「页面在别处」的情况；</li>
 *   <li>{@code X-CSRF-Token} 请求头等于 {@code pcb_csrf} cookie——挡住「同源但不是我们的 JS」的情况。
 *       攻击者能自动带上 cookie，但读不到它，也就填不出这个头。</li>
 * </ul>
 *
 * <p>用常量时间比较：普通 {@code String.equals} 会在第一个不同字节处返回，理论上可以被
 * 逐字节试出来。
 *
 * <p>只在 Servlet Web 上下文里注册：worker / migration 角色没有请求，也就不需要这个过滤器；
 * 而它依赖的 {@code SecurityErrorWriter} 同样只在 Web 上下文里存在，无条件注册会让
 * 非 Web 角色启动失败。
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CsrfGuardFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CsrfGuardFilter.class);

    /** 需要 CSRF 保护的路径（POST）。其余路径不经过本过滤器。 */
    private static final Set<String> PROTECTED_PATHS = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout");

    private final AuthProperties properties;

    private final AuthCookieWriter cookieWriter;

    private final SecurityErrorWriter errorWriter;

    public CsrfGuardFilter(AuthProperties properties, AuthCookieWriter cookieWriter, SecurityErrorWriter errorWriter) {
        this.properties = properties;
        this.cookieWriter = cookieWriter;
        this.errorWriter = errorWriter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod())
                || !PROTECTED_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !origin.isBlank() && !isAllowedOrigin(origin, request)) {
            log.debug("CSRF 校验失败：Origin 不同源 origin={} host={}", origin, request.getHeader(HttpHeaders.HOST));
            reject(request, response);
            return;
        }
        String headerToken = request.getHeader(properties.getCsrf().getHeaderName());
        Optional<String> cookieToken = cookieWriter.readCsrf(request);
        if (headerToken == null || headerToken.isBlank() || cookieToken.isEmpty()
                || !constantTimeEquals(headerToken, cookieToken.get())) {
            log.debug("CSRF 校验失败：缺少或不匹配的 {} header", properties.getCsrf().getHeaderName());
            reject(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        errorWriter.write(request, response, HttpStatus.UNAUTHORIZED,
                ErrorKey.CSRF_TOKEN_INVALID, "CSRF token is missing or invalid.");
    }

    /**
     * 同源判定。{@code Origin} 缺失时放行：非浏览器客户端（curl、集成测试）本来就不会带它，
     * 它们也不存在「被别的站点利用」的场景——没有浏览器替它们自动附加 cookie。
     */
    private boolean isAllowedOrigin(String origin, HttpServletRequest request) {
        List<String> allowed = properties.getCsrf().getAllowedOrigins();
        if (allowed != null && !allowed.isEmpty() && allowed.contains(origin)) {
            return true;
        }
        String host = request.getHeader(HttpHeaders.HOST);
        if (host == null || host.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(origin);
            if (uri.getHost() == null) {
                return false;
            }
            int port = uri.getPort();
            String originHostPort = uri.getHost() + (port == -1 ? "" : ":" + port);
            if (originHostPort.equalsIgnoreCase(host)) {
                return true;
            }
            // 默认端口省略写法：https://host 与 Host: host:443 等价，反之亦然。
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            String defaultPort = "https".equals(scheme) ? ":443" : "http".equals(scheme) ? ":80" : "";
            return !defaultPort.isEmpty() && (uri.getHost() + defaultPort).equalsIgnoreCase(host);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }
}
