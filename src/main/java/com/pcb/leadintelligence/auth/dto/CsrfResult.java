package com.pcb.leadintelligence.auth.dto;

/**
 * CSRF 令牌，对应契约 {@code components.schemas.CsrfResult}。
 *
 * <p>同一个值会写进 {@code pcb_csrf} cookie 并在此返回：前端把响应体里的值放进
 * {@code X-CSRF-Token} 请求头，服务端比对「头 == cookie」。只返回在响应体里（而不要求
 * 前端读 cookie）是为了让跨端口的前端开发服务器也能工作。
 */
public record CsrfResult(String csrfToken) {
}
