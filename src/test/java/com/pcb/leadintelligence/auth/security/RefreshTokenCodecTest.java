package com.pcb.leadintelligence.auth.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * refresh 令牌编解码的单元证据（Q-06 的「摘要」前提）。
 *
 * <p>三个断言对应三条安全性质：原文足够长且不可预测、每次不同、摘要稳定且不可逆推。
 */
class RefreshTokenCodecTest {

    private final RefreshTokenCodec codec = new RefreshTokenCodec();

    @Test
    void newTokenIsUrlSafeAndLongEnough() {
        String token = codec.newToken();
        // 32 字节 Base64URL 无填充 = 43 个字符；契约要求「高熵随机值」。
        assertThat(token).hasSize(43);
        assertThat(token).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void newTokenDiffersEveryTime() {
        assertThat(codec.newToken()).isNotEqualTo(codec.newToken());
    }

    @Test
    void digestIsStableSha256Hex() {
        String token = "a-fixed-refresh-token";
        String digest = codec.digest(token);
        // CHAR(64) 列：64 位十六进制。
        assertThat(digest).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(codec.digest(token)).isEqualTo(digest);
        assertThat(codec.digest(token + "x")).isNotEqualTo(digest);
    }
}
