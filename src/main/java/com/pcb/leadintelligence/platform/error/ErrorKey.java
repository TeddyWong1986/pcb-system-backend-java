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
     * AI 未配置：供应商为 NONE、缺少外发所需 baseUrl/model，或没有可用凭据。
     *
     * <p>J21 按 {@code M1-CONTRACT-FREEZE.md} §9 CHG-02 新增。用 409 而不是 422：
     * 请求本身合法，是「当前 Owner 的配置状态」不允许执行；客户端应引导到设置页而不是改请求体。
     */
    AI_NOT_CONFIGURED(HttpStatus.CONFLICT),

    /**
     * 供应商拒绝了凭据（HTTP 401/403）。与 {@link #AI_NOT_CONFIGURED} 区分：
     * 配置齐全但密钥无效，换 key 才能恢复，重试没有意义。
     */
    AI_AUTH_FAILED(HttpStatus.BAD_GATEWAY),

    /**
     * 供应商连通但结果不可用：5xx、连接失败、响应不是约定 JSON、字段/枚举/证据校验失败。
     * 与 {@link #AI_TIMEOUT} 区分：有响应但内容不可接受。
     */
    AI_UPSTREAM_ERROR(HttpStatus.BAD_GATEWAY),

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

    /**
     * 供应商在配置的超时内没有响应（连接或读取超时）。
     *
     * <p>J21 按 CHG-02 新增。请求未产生业务副作用，可重试；运行台账保留
     * {@code TIMEOUT} 失败记录与请求 ID，供人工判断是否再次发起。
     */
    AI_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT),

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
