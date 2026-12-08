package com.pcb.leadintelligence.platform.persistence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 请求指纹：SHA-256(method + "\n" + path + "\n" + body)。
 *
 * <p>幂等记录的 {@code request_fingerprint} 列存十六进制摘要；同键同体重放时指纹一致，
 * 同键异体时指纹不同，命中 {@code IDEMPOTENCY_CONFLICT}（409）。
 *
 * <p>调用方须先把请求体规范化为稳定 JSON（键序一致、无空白差异）再传入，
 * 避免等价请求因序列化差异被误判为冲突。
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(String method, String path, String normalizedBody) {
        String material = (method == null ? "" : method) + "\n"
                + (path == null ? "" : path) + "\n"
                + (normalizedBody == null ? "" : normalizedBody);
        return sha256Hex(material);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
