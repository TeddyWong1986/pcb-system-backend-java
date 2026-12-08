package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.observability.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 在 DispatcherServlet 之前写错误体（Spring Security 的 401/403）。
 *
 * <p>安全过滤器链里的失败不会被 {@code @RestControllerAdvice} 捕获，必须自己写响应。早先这里是
 * 手工拼接的 JSON 字符串，{@code message} 里一旦出现引号就会产出坏 JSON，也没法复用
 * {@link ApiErrorResponse} 的类型约束；现在统一交给同一个 {@link ObjectMapper}，
 * 保证 401/403 与业务错误的形状、时间戳精度、{@code data:null} 完全一致。
 */
public final class SecurityErrorWriter {

    private static final Logger log = LoggerFactory.getLogger(SecurityErrorWriter.class);

    private final ObjectMapper objectMapper;

    public SecurityErrorWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                      ErrorKey errorKey, String message) throws IOException {
        if (response.isCommitted()) {
            log.debug("响应已提交，跳过安全错误体写入 errorKey={}", errorKey);
            return;
        }
        Object requestId = request.getAttribute(RequestIdFilter.MDC_REQUEST_ID);
        if (requestId != null) {
            response.setHeader(RequestIdFilter.HEADER, requestId.toString());
        }
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiErrorResponse body = ApiErrorResponse.of(status.value(), message, ErrorDetails.of(errorKey.name()));
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
