package com.pcb.leadintelligence.platform.observability;

import com.pcb.leadintelligence.platform.role.RunRoleHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 把请求标识与运行角色放进 MDC，使日志行可以按 {@code X-Request-Id} 串起来。
 *
 * <p>契约要求服务端回显 {@code X-Request-Id}（{@code API-CONTRACT.md} §1.1）：调用方带了就沿用，
 * 没带则生成。只接受安全字符，避免把任意内容写进日志与响应头。
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_REQUEST_ID = "requestId";
    public static final String MDC_ROLE = "appRole";

    private static final int MAX_LENGTH = 64;

    private final String role;

    public RequestIdFilter(RunRoleHolder runRoleHolder) {
        this.role = runRoleHolder.role().value();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = normalize(request.getHeader(HEADER));
        // 同时放进 request attribute：MVC 的异常处理器与 controller 要能在 MDC 之外读到它
        // （异步派发与安全过滤器链里 MDC 已清理，只有 attribute 还在）。
        request.setAttribute(MDC_REQUEST_ID, requestId);
        MDC.put(MDC_REQUEST_ID, requestId);
        MDC.put(MDC_ROLE, role);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_ROLE);
        }
    }

    private static String normalize(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return UUID.randomUUID().toString();
        }
        String trimmed = candidate.trim();
        if (trimmed.length() > MAX_LENGTH || !trimmed.matches("[A-Za-z0-9._:-]+")) {
            return UUID.randomUUID().toString();
        }
        return trimmed;
    }
}
