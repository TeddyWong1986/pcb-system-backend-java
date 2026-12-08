package com.pcb.leadintelligence.auth.security;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * refresh 令牌的生成与摘要。
 *
 * <p>原文是 32 字节密码学随机数的 Base64URL 编码（43 字符，256 位熵），**只出现在 cookie 里**；
 * 数据库存的是它的 SHA-256 十六进制摘要。为什么不用 BCrypt 存 refresh：refresh 是高熵随机值，
 * 不需要抗暴力破解的慢哈希，而每次刷新都要校验一次，BCrypt 的成本会成为登录路径上的固定开销。
 * 反过来，为什么不用明文存：数据库备份或误查询泄露时，明文 refresh 可以直接冒充用户。
 */
@Component
public class RefreshTokenCodec {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String digest(String token) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", ex);
        }
    }
}
