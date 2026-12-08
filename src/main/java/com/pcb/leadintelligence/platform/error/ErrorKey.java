package com.pcb.leadintelligence.platform.error;

import org.springframework.http.HttpStatus;

/**
 * M1 冻结的传输层错误键（{@code api-integration/M1-CONTRACT-FREEZE.md} §3）。
 *
 * <p>每个键固定一个 HTTP 状态，客户端用 {@code details.errorKey} 分支做本地化提示，不会去猜
 * {@code message} 文本。新增键必须走冻结记录的变更流程，不允许在实现里临时拼字符串。
 */
public enum ErrorKey {

    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST),
    INVALID_CREDENTIALS(HttpStatus.BAD_REQUEST),

    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    CSRF_TOKEN_INVALID(HttpStatus.UNAUTHORIZED),

    FORBIDDEN(HttpStatus.FORBIDDEN),

    NOT_FOUND(HttpStatus.NOT_FOUND),

    STALE_VERSION(HttpStatus.CONFLICT),
    COMPANY_ARCHIVED(HttpStatus.CONFLICT),
    CONTACT_ARCHIVED(HttpStatus.CONFLICT),
    DUPLICATE_DOMAIN(HttpStatus.CONFLICT),
    DUPLICATE_CONTACT_EMAIL(HttpStatus.CONFLICT),
    STATE_CONFLICT(HttpStatus.CONFLICT),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT),

    VALIDATION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY),
    PAGE_SIZE_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY),
    UNSUPPORTED_SORT(HttpStatus.UNPROCESSABLE_ENTITY),
    UNSUPPORTED_FILTER(HttpStatus.UNPROCESSABLE_ENTITY),

    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),

    /**
     * 部署层容量不足：数据库连接池取连接超时、拿不到事务连接、或语句超过
     * {@code default-statement-timeout}。
     *
     * <p>与 {@link #INTERNAL_ERROR} 的区别是**可重试**：请求根本没被处理，服务本身没有缺陷。
     * 契约要求这类失败返回规范的 503 而不是 500（{@code BACKEND-DEPLOYMENT.md} 连接预算一节），
     * 否则网关无法按状态码摘流、客户端也不会退避重试。新增于 J04，走
     * {@code M1-CONTRACT-FREEZE.md} §9.1 变更流程（CHG-01）。
     *
     * <p>枚举顺序与 {@code contracts/openapi/pcb-v1.yaml} 的 {@code ErrorKey.enum} 一致，按 HTTP 状态码升序。
     */
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),

    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorKey(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    public int code() {
        return status.value();
    }
}
