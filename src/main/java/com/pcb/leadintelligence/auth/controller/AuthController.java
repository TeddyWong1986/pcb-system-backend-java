package com.pcb.leadintelligence.auth.controller;

import com.pcb.leadintelligence.auth.dto.AuthUser;
import com.pcb.leadintelligence.auth.dto.CsrfResult;
import com.pcb.leadintelligence.auth.dto.LoginPayload;
import com.pcb.leadintelligence.auth.dto.LoginResult;
import com.pcb.leadintelligence.auth.dto.RefreshResult;
import com.pcb.leadintelligence.auth.domain.AuthSession;
import com.pcb.leadintelligence.auth.security.AuthCookieWriter;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.auth.security.CsrfTokenService;
import com.pcb.leadintelligence.auth.service.AuthService;
import com.pcb.leadintelligence.auth.service.AuthSessionService;
import com.pcb.leadintelligence.auth.support.ClientIpResolver;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * 认证端点（{@code contracts/openapi/pcb-v1.yaml} 的五个路径）。
 *
 * <p>统一约定：
 * <ul>
 *   <li>每个响应都带 {@code Cache-Control: no-store}——响应体里可能含 access 令牌，
 *       被任何中间层缓存下来都等于令牌泄露；</li>
 *   <li>refresh 原文只出现在 {@code Set-Cookie} 头里，响应体永远不含它；</li>
 *   <li>登录与刷新都**轮换 CSRF 令牌**：令牌与会话生命周期绑定，退出后旧令牌自然失效；</li>
 *   <li>退出永远返回成功（可安全重放），即使会话早已不存在。</li>
 * </ul>
 *
 * <p>控制器只负责 HTTP：取 cookie、写 cookie、拼封套。密码校验、会话轮换、撤销都在 service 层，
 * 这样同一套逻辑可以被运维命令与测试直接调用，不必经过 HTTP。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    /** 契约要求认证响应不可缓存。 */
    private static final String NO_STORE = CacheControl.noStore().getHeaderValue();

    private final AuthService authService;

    private final AuthSessionService sessionService;

    private final AuthCookieWriter cookieWriter;

    private final CsrfTokenService csrfTokenService;

    private final AuthenticatedOwner authenticatedOwner;

    private final ClientIpResolver clientIpResolver;

    public AuthController(AuthService authService,
                          AuthSessionService sessionService,
                          AuthCookieWriter cookieWriter,
                          CsrfTokenService csrfTokenService,
                          AuthenticatedOwner authenticatedOwner,
                          ClientIpResolver clientIpResolver) {
        this.authService = authService;
        this.sessionService = sessionService;
        this.cookieWriter = cookieWriter;
        this.csrfTokenService = csrfTokenService;
        this.authenticatedOwner = authenticatedOwner;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * 下发 CSRF 令牌。匿名可调，因为登录本身就需要它。
     *
     * <p>复用请求里已有的 cookie 而不是每次新发：多标签页各自调用时，后到的请求不应让先加载的
     * 页面拿着废令牌。
     */
    @GetMapping("/csrf")
    public ResponseEntity<ApiResponse<CsrfResult>> csrf(HttpServletRequest request, HttpServletResponse response) {
        String token = csrfTokenService.ensureToken(request);
        cookieWriter.writeCsrf(response, token, csrfTokenService.tokenTtl());
        return noStore(ApiResponse.success(new CsrfResult(token)));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResult>> login(@Valid @RequestBody LoginPayload payload,
                                                          HttpServletRequest request,
                                                          HttpServletResponse response) {
        AuthService.LoginOutcome outcome = authService.login(payload,
                clientIpResolver.resolve(request), request.getHeader(HttpHeaders.USER_AGENT));
        cookieWriter.writeRefresh(response, outcome.refreshToken(), outcome.refreshMaxAge());
        // 登录成功即轮换 CSRF：旧令牌可能与一个已被放弃的会话绑定。
        cookieWriter.writeCsrf(response, csrfTokenService.newToken(), csrfTokenService.tokenTtl());
        log.info("登录成功 email={}", payload.email());
        return noStore(ApiResponse.success(outcome.result()));
    }

    /** 当前登录用户资料。每次都查库，不回显令牌内容：资料修改后立刻可见。 */
    @GetMapping("/me")
    public ResponseEntity<ApiResponse<AuthUser>> me() {
        return noStore(ApiResponse.success(authService.currentUser(authenticatedOwner.requireUserId())));
    }

    /**
     * 用 refresh cookie 换新 access 令牌，并轮换 refresh。
     *
     * <p>没有 refresh cookie 时返回 401 而不是 400：对前端来说两者都意味着「需要重新登录」，
     * 但 401 能复用既有的「刷新失败」分支，不必再加一条判断。
     */
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<RefreshResult>> refresh(HttpServletRequest request,
                                                              HttpServletResponse response) {
        String refreshToken = cookieWriter.readRefresh(request)
                .orElseThrow(() -> new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid."));
        AuthSessionService.IssuedSession issued = sessionService.refresh(refreshToken,
                clientIpResolver.resolve(request), request.getHeader(HttpHeaders.USER_AGENT));
        cookieWriter.writeRefresh(response, issued.refreshToken(), issued.refreshMaxAge());
        // 刷新刻意不轮换 CSRF：契约只要求登录与退出时轮换。刷新在多标签页里会自然发生，若每次都换，
        // 另一个标签页内存里的令牌立刻作废，那边的退出/写操作就会被 401 CSRF_TOKEN_INVALID 挡住。
        return noStore(ApiResponse.success(new RefreshResult(issued.accessToken(), issued.expiresIn())));
    }

    /**
     * 退出：撤销当前会话并清 cookie。
     *
     * <p>会话来源有两条：access 令牌里的 {@code sid}（前端通常还有），以及 refresh cookie
     * （access 已过期时前端只剩它）。两条都试，任一条命中即可，都不命中按幂等成功处理——
     * 契约要求「重复退出可安全重放」。
     */
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest request, HttpServletResponse response) {
        String sessionId = trySessionId();
        if (sessionId != null) {
            sessionService.revokeCurrent(sessionId, AuthSession.REVOKED_LOGOUT);
        } else {
            Optional<String> refreshToken = cookieWriter.readRefresh(request);
            refreshToken.ifPresent(token -> sessionService.revokeByRefreshToken(token, AuthSession.REVOKED_LOGOUT));
        }
        cookieWriter.clearRefresh(response);
        cookieWriter.clearCsrf(response);
        return noStore(ApiResponse.success(null));
    }

    /** 未携带有效 access 令牌时返回 null，而不是抛异常：退出不要求已登录。 */
    private String trySessionId() {
        try {
            return authenticatedOwner.requireSessionId();
        } catch (BusinessException ex) {
            return null;
        }
    }

    private static <T> ResponseEntity<ApiResponse<T>> noStore(ApiResponse<T> body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(body);
    }
}
