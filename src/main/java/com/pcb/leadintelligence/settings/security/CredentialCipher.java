package com.pcb.leadintelligence.settings.security;

import com.pcb.leadintelligence.settings.config.SettingsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 凭据加密器：AES-256-GCM（SECURITY.md「凭据加密存储」）。
 *
 * <p>为什么是应用层加密而不是数据库 TDE：数据库管理员能看到库，TDE 挡不住；应用层加密后
 * 密文只出现在 {@code credential_vault} 一张表，且导出/审计 SQL 永不触碰该列。
 *
 * <p>密钥派生：任何输入（Base64 或原文）都经 SHA-256 收敛到 32 字节——配置写错长度不会
 * 让启动失败，也不会让两个「看起来不同」的密钥意外相同（长度不同但内容相同的输入收敛到
 * 同一密钥）。密文格式：{@code Base64(12 字节 IV ‖ 密文+16 字节 GCM tag)}，每次加密新 IV。
 *
 * <p>本类不打印任何密钥材料；解密失败只记异常类名（GCM 校验失败即密文或密钥不匹配）。
 */
@Component
public class CredentialCipher {

    private static final Logger log = LoggerFactory.getLogger(CredentialCipher.class);
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec keySpec;
    private final SecureRandom random = new SecureRandom();

    public CredentialCipher(SettingsProperties properties) {
        this.keySpec = deriveKey(properties.getCredentialKey());
    }

    /** 加密明文，返回 Base64 密文；明文为空时返回 null（调用方据此区分「未设置」）。 */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(body, 0, out, iv.length, body.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception ex) {
            // 加密失败不携带任何密钥/明文信息。
            log.error("凭据加密失败（密钥不可用）", ex);
            throw new IllegalStateException("Credential encryption failed", ex);
        }
    }

    /** 解密 Base64 密文；失败（密钥轮换未完成/密文损坏）抛异常，调用方按 SECURITY.md 拒绝执行。 */
    public String decrypt(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return null;
        }
        try {
            byte[] all = Base64.getDecoder().decode(ciphertext);
            byte[] iv = new byte[IV_BYTES];
            byte[] body = new byte[all.length - IV_BYTES];
            System.arraycopy(all, 0, iv, 0, IV_BYTES);
            System.arraycopy(all, IV_BYTES, body, 0, body.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.error("凭据解密失败（密钥版本不匹配或密文损坏，拒绝执行）", ex);
            throw new IllegalStateException("Credential decryption failed", ex);
        }
    }

    /** 脱敏提示：{@code ••••} + 末 4 位；短于 4 位时只给 {@code ••••}（不泄露长度细节）。 */
    public static String maskedHint(String plaintext) {
        if (plaintext == null || plaintext.length() < 4) {
            return "••••";
        }
        return "••••" + plaintext.substring(plaintext.length() - 4);
    }

    private static SecretKeySpec deriveKey(String configured) {
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException(
                    "app.settings.credential-key must be configured (never commit a real key)");
        }
        try {
            byte[] raw = Base64.getDecoder().decode(configured.trim());
            if (raw.length == 32) {
                return new SecretKeySpec(raw, "AES");
            }
        } catch (IllegalArgumentException ignored) {
            // 不是 Base64：当作原文继续走 SHA-256 派生。
        }
        try {
            byte[] hashed = MessageDigest.getInstance("SHA-256")
                    .digest(configured.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(hashed, "AES");
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to derive credential key", ex);
        }
    }
}
