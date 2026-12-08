package com.pcb.leadintelligence.platform.error;

import com.pcb.leadintelligence.platform.web.ApiErrorResponse;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.validation.FieldError;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;

/**
 * MVC 侧统一错误映射：把校验失败、请求体不可读、参数类型不匹配、找不到路由等翻译成冻结的错误封套
 * （{@code M1-CONTRACT-FREEZE.md} §3）。
 *
 * <p>这里刻意**不**处理 {@code AccessDeniedException}/{@code AuthenticationException}：
 * 那两类发生在 Spring Security 过滤器链里，早于 DispatcherServlet，必须由
 * {@code SecurityConfiguration} 的 entry point / handler 输出，否则响应会退化成默认 HTML
 * 或空体。
 *
 * <p>500 分支只记录日志、不外泄异常消息与堆栈：消息可能含 SQL 片段或内部路径。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** 面向开发者的英文单句（契约 {@code message} 的语言约定，见 pcb-v1.yaml §5）。 */
    private static final String MSG_MALFORMED_BODY = "Malformed request body.";
    private static final String MSG_VALIDATION_FAILED = "Request validation failed.";
    private static final String MSG_NOT_FOUND = "Resource not found.";
    private static final String MSG_INTERNAL = "An unexpected error occurred.";
    private static final String MSG_SERVICE_UNAVAILABLE =
            "The service is temporarily unable to handle the request. Please retry shortly.";

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusiness(BusinessException ex, HttpServletRequest request) {
        ErrorDetails details = ex.details() != null
                ? ex.details()
                : ErrorDetails.of(ex.errorKey().name());
        HttpStatus status = ex.errorKey().status();
        if (status.is5xxServerError()) {
            log.error("业务异常被归到 5xx（应改用 INTERNAL_ERROR 路径）requestId={} path={}",
                    request.getAttribute("requestId"), request.getRequestURI(), ex);
        } else {
            log.debug("受控业务错误 requestId={} errorKey={} path={}",
                    request.getAttribute("requestId"), ex.errorKey(), request.getRequestURI());
        }
        return withRetryAfter(ResponseEntity.status(status), details)
                .body(ApiErrorResponse.of(status.value(), ex.getMessage(), details));
    }

    /**
     * 限流响应必须带 {@code Retry-After}：契约把它列在 429 的响应头里，而 {@code details}
     * 里的 {@code retryAfterSeconds} 是给程序读的。只写后者会让「按 Retry-After 退避」的标准客户端
     * 拿不到值，只能自己猜。
     */
    private static ResponseEntity.BodyBuilder withRetryAfter(ResponseEntity.BodyBuilder builder,
                                                             ErrorDetails details) {
        Object seconds = details.extras().get("retryAfterSeconds");
        if (seconds instanceof Number number) {
            return builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(number.longValue()));
        }
        return builder;
    }

    /** Bean Validation 失败：{@code @Valid} 请求体，转成 {@code details.fieldErrors[]}。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidBody(MethodArgumentNotValidException ex) {
        List<FieldErrorItem> items = new ArrayList<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            items.add(new FieldErrorItem(
                    error.getField(),
                    FieldErrorItem.classify(error.getCode()),
                    error.getDefaultMessage()));
        }
        ex.getBindingResult().getGlobalErrors().forEach(error ->
                items.add(new FieldErrorItem(error.getObjectName(), FieldErrorItem.INVALID_VALUE, error.getDefaultMessage())));
        return validationFailure(items);
    }

    /** 方法参数（{@code @RequestParam}/{@code @PathVariable} 上的约束）校验失败。 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodValidation(HandlerMethodValidationException ex) {
        List<FieldErrorItem> items = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String field = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(error -> items.add(new FieldErrorItem(
                    field == null ? "parameter" : field,
                    FieldErrorItem.INVALID_VALUE,
                    error.getDefaultMessage())));
        });
        return validationFailure(items);
    }

    /** 请求体不是合法 JSON、或字段类型无法反序列化（含未声明的枚举值）。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadable(HttpMessageNotReadableException ex) {
        log.debug("请求体无法解析", ex);
        return malformed(MSG_MALFORMED_BODY);
    }

    /** 查询参数类型不匹配，例如 {@code page=abc}。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return malformed("Parameter " + ex.getName() + " has an invalid type.");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex) {
        return malformed("Missing required parameter: " + ex.getParameterName() + ".");
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNoHandler(Exception ex) {
        HttpStatus status = HttpStatus.NOT_FOUND;
        return ResponseEntity.status(status)
                .body(ApiErrorResponse.of(status.value(), MSG_NOT_FOUND, ErrorDetails.of(ErrorKey.NOT_FOUND.name())));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return malformed("HTTP method " + ex.getMethod() + " is not supported for this resource.");
    }

    @ExceptionHandler({HttpMediaTypeNotSupportedException.class, HttpMediaTypeNotAcceptableException.class})
    public ResponseEntity<ApiErrorResponse> handleMediaType(Exception ex) {
        return malformed("Unsupported Content-Type.");
    }

    /**
     * 部署层容量不足：连接池取连接超时、拿不到事务连接、或语句超过 {@code default-statement-timeout}。
     *
     * <p>这三类都发生在**业务代码执行之前或之外**，请求没有产生任何副作用，属于「稍后重试即可成功」，
     * 因此映射成 503 而不是 500（{@code BACKEND-DEPLOYMENT.md} 连接预算一节、Q-03）。
     * 500 会让客户端放弃重试，也会让网关把健康的副本一起摘掉。
     *
     * <p>刻意不捕获宽泛的 {@code DataAccessException}：SQL 语法错误、约束冲突是代码缺陷或业务冲突，
     * 必须继续走 500/409，否则真正的 bug 会被伪装成「过载」。
     */
    @ExceptionHandler({
            CannotGetJdbcConnectionException.class,
            CannotCreateTransactionException.class,
            QueryTimeoutException.class,
            SQLTransientConnectionException.class
    })
    public ResponseEntity<ApiErrorResponse> handleCapacity(Exception ex, HttpServletRequest request) {
        log.warn("数据库容量不足，返回 503 requestId={} path={} cause={}",
                request.getAttribute("requestId"), request.getRequestURI(), ex.getClass().getSimpleName());
        HttpStatus status = HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(ApiErrorResponse.of(
                status.value(), MSG_SERVICE_UNAVAILABLE, ErrorDetails.of(ErrorKey.SERVICE_UNAVAILABLE.name())));
    }

    /** 兜底：未被识别的异常一律 500，且只回固定文案。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("未处理的异常 requestId={} path={}", request.getAttribute("requestId"), request.getRequestURI(), ex);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(status)
                .body(ApiErrorResponse.of(status.value(), MSG_INTERNAL, ErrorDetails.of(ErrorKey.INTERNAL_ERROR.name())));
    }

    private static ResponseEntity<ApiErrorResponse> validationFailure(List<FieldErrorItem> items) {
        HttpStatus status = HttpStatus.UNPROCESSABLE_ENTITY;
        ErrorDetails details = ErrorDetails.Builder.key(ErrorKey.VALIDATION_FAILED.name())
                .fieldErrors(items)
                .build();
        return ResponseEntity.status(status).body(ApiErrorResponse.of(status.value(), MSG_VALIDATION_FAILED, details));
    }

    private static ResponseEntity<ApiErrorResponse> malformed(String message) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status)
                .body(ApiErrorResponse.of(status.value(), message, ErrorDetails.of(ErrorKey.MALFORMED_REQUEST.name())));
    }
}
