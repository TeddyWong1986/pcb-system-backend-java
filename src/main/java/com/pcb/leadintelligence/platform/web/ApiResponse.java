package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 成功响应封套 {@code {code, message, data, timestamp}}（{@code API-CONTRACT.md} §1）。
 *
 * <p><b>封套里的 {@code code} 恒为 200</b>，HTTP 状态才表达 200/201/202。这不是随手写的约定：
 * Vue 的拦截器（{@code front-vue/src/api/http.ts}）只在 {@code body.code === 200} 时解包
 * {@code body.data}，任何其它值都会被当成业务错误抛出。因此「创建返回 201」必须落在 HTTP 状态上，
 * 封套 {@code code} 仍写 200，否则 Vue 侧会把一次成功的创建当成失败。
 *
 * <p>{@code data} 为 {@code null} 时也要输出（契约要求「无数据返回 {@code data:null}」），
 * 所以本类显式覆盖全局的 {@code default-property-inclusion: non_null}。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiResponse<T>(int code, String message, T data, Instant timestamp) {

    /** 与 {@code front-vue/src/api/http.ts} 的 {@code SUCCESS_CODE} 对齐。 */
    public static final int SUCCESS_CODE = 200;
    public static final String SUCCESS_MESSAGE = "success";

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(SUCCESS_CODE, SUCCESS_MESSAGE, data, now());
    }

    /** HTTP 201（已创建资源）——封套 code 仍为 200，见类注释。 */
    public static <T> ApiResponse<T> created(T data) {
        return success(data);
    }

    /** HTTP 202（异步受理）——封套 code 仍为 200，见类注释。 */
    public static <T> ApiResponse<T> accepted(T data) {
        return success(data);
    }

    /** 统一时间戳精度：毫秒，UTC。避免同一进程里出现带纳秒与不带纳秒两种格式。 */
    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
