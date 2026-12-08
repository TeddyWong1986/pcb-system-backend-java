package com.pcb.leadintelligence.platform.error;

import com.pcb.leadintelligence.platform.web.ErrorDetails;

/**
 * 受控业务异常：携带冻结的 {@link ErrorKey} 与可选详情。
 *
 * <p>用法约定：Service 在判定归属、状态、版本、唯一性失败时抛本异常，由
 * {@code ApiExceptionHandler} 统一翻译成错误封套。禁止用它表达程序缺陷——那是
 * {@code INTERNAL_ERROR} 的职责，两者在日志级别和是否泄露细节上不同。
 */
public class BusinessException extends RuntimeException {

    private final ErrorKey errorKey;
    private final transient ErrorDetails details;

    public BusinessException(ErrorKey errorKey, String message) {
        this(errorKey, message, null, null);
    }

    public BusinessException(ErrorKey errorKey, String message, ErrorDetails details) {
        this(errorKey, message, details, null);
    }

    public BusinessException(ErrorKey errorKey, String message, ErrorDetails details, Throwable cause) {
        super(message, cause);
        this.errorKey = errorKey;
        this.details = details;
    }

    public ErrorKey errorKey() {
        return errorKey;
    }

    /**
     * {@code details} 可以为 null：调用方没给上下文时，处理器会补一个只含 {@code errorKey} 的对象，
     * 保证响应里 {@code details.errorKey} 永远存在（Vue 的 {@code isErrorEnvelope} 依赖 code/message，
     * 但错误分支依赖 {@code details.errorKey}）。
     */
    public ErrorDetails details() {
        return details;
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(ErrorKey.NOT_FOUND, message);
    }

    public static BusinessException validation(ErrorDetails details, String message) {
        return new BusinessException(ErrorKey.VALIDATION_FAILED, message, details);
    }
}
