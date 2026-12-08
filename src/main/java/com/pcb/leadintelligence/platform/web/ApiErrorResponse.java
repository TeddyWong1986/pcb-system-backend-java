package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.springframework.http.HttpStatus;

import java.time.Instant;

/**
 * 失败封套：{@code {code, message, data:null, timestamp, details}}（D-M1-24）。
 *
 * <p>{@code code} 与 HTTP 状态码一致，因此 Vue 侧 {@code isErrorEnvelope} 判定之后无需再读
 * {@code response.status} 就能拿到业务语义；这也让「HTTP 200 + code 4090」这类旧 Mock 形态
 * （见 {@code VUE-CONTRACT-DIFF.md} D-05）在类型上不再可能被当成成功。
 *
 * <p>{@code data} 固定序列化为 {@code null} 而不是省略：契约里它出现在结构体定义中，省略会让
 * 「缺字段」与「值为 null」两种语义在前端混在一起（D-M1-09）。
 *
 * <p>时间戳与成功封套共用同一精度（毫秒、UTC），避免同一响应流里出现两种格式。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiErrorResponse(int code, String message, Object data, Instant timestamp, ErrorDetails details) {

    public static ApiErrorResponse of(int code, String message, ErrorDetails details) {
        return new ApiErrorResponse(code, message, null, ApiResponse.now(), details);
    }

    public static ApiErrorResponse of(HttpStatus status, ErrorKey errorKey, String message) {
        return of(status.value(), message, ErrorDetails.of(errorKey.name()));
    }

    public static ApiErrorResponse of(HttpStatus status, String message, ErrorKey errorKey) {
        return of(status.value(), message, ErrorDetails.of(errorKey.name()));
    }

    /** 无错误键的失败（只在请求尚未进入业务层、错误键无意义时使用）。 */
    public static ApiErrorResponse of(HttpStatus status, String message) {
        return of(status.value(), message, null);
    }
}
