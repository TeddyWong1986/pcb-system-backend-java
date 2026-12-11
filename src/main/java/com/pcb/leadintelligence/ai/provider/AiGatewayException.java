package com.pcb.leadintelligence.ai.provider;

import com.pcb.leadintelligence.platform.error.ErrorKey;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 上游失败：携带冻结错误键与可安全外泄的上下文（不含凭据、不含 prompt 原文）。
 *
 * <p>三个子类语义不同，调用方据此决定「去设置、换密钥、重试或人工复核」：
 * {@code AI_NOT_CONFIGURED} / {@code AI_AUTH_FAILED} / {@code AI_UPSTREAM_ERROR} / {@code AI_TIMEOUT}。
 */
public class AiGatewayException extends RuntimeException {

    private final ErrorKey errorKey;
    private final Map<String, Object> details;

    public AiGatewayException(ErrorKey errorKey, String message) {
        this(errorKey, message, Map.of());
    }

    public AiGatewayException(ErrorKey errorKey, String message, Map<String, Object> details) {
        super(message);
        this.errorKey = errorKey;
        this.details = details == null ? Map.of() : new LinkedHashMap<>(details);
    }

    public ErrorKey errorKey() {
        return errorKey;
    }

    public Map<String, Object> details() {
        return details;
    }
}
