package com.pcb.leadintelligence.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登录请求体，对应契约 {@code components.schemas.LoginPayload}。
 *
 * <p>这里**只做格式校验**（非空、长度），不做「邮箱是否存在」「密码是否正确」的判断：
 * 后者统一返回 {@code 400 INVALID_CREDENTIALS}，而不是 422 —— 否则攻击者能通过状态码
 * 区分「这个邮箱没注册」和「密码错了」。
 *
 * <p>密码不在 getter/toString 里出现：record 的 {@code toString()} 会打印全部字段，
 * 所以这里重写 {@code toString()}，避免任何日志语句顺手把密码写进文件。
 */
public record LoginPayload(
        @NotBlank(message = "email is required")
        @Size(max = 254, message = "email must be at most 254 characters")
        String email,

        @NotBlank(message = "password is required")
        @Size(min = 8, max = 128, message = "password must be between 8 and 128 characters")
        String password) {

    @Override
    public String toString() {
        return "LoginPayload[email=" + email + ", password=***]";
    }
}
