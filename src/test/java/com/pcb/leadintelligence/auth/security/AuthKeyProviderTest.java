package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 签名密钥的装配规则。
 *
 * <p>重点不在 RSA 本身（那是 JDK 的事），而在三条部署约定：
 * 未配置时本地能起来、生产缺密钥必须起不来、只给私钥时能推导出公钥。
 */
class AuthKeyProviderTest {

    @Test
    void generatesTemporaryKeyPairWhenNothingConfigured() {
        AuthKeyProvider provider = new AuthKeyProvider(new AuthProperties());

        assertThat(provider.privateKey()).isNotNull();
        assertThat(provider.publicKey()).isNotNull();
        assertThat(provider.privateKey().getModulus()).isEqualTo(provider.publicKey().getModulus());
        assertThat(provider.jwk().getKeyID()).isEqualTo("k1");
    }

    @Test
    void failsFastWhenKeyRequiredButMissing() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setRequireConfiguredKey(true);

        assertThatThrownBy(() -> new AuthKeyProvider(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.auth.jwt.private-key");
    }

    @Test
    void acceptsPemPrivateKeyAndDerivesPublicKey() throws Exception {
        KeyPair pair = generate();
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setPrivateKey(pem("PRIVATE KEY", pair.getPrivate().getEncoded()));

        AuthKeyProvider provider = new AuthKeyProvider(properties);

        assertThat(provider.privateKey().getModulus()).isEqualTo(((RSAPrivateKey) pair.getPrivate()).getModulus());
        // 没配公钥时从私钥推导，模数必须与私钥一致，否则签出去的令牌验不过。
        assertThat(provider.publicKey().getModulus()).isEqualTo(((RSAPrivateKey) pair.getPrivate()).getModulus());
    }

    @Test
    void acceptsBareBase64AndEscapedNewlines() throws Exception {
        KeyPair pair = generate();
        String base64 = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        String withEscapes = base64.substring(0, 64) + "\\n" + base64.substring(64);

        AuthProperties properties = new AuthProperties();
        properties.getJwt().setPrivateKey(withEscapes);

        assertThat(new AuthKeyProvider(properties).privateKey()).isNotNull();
    }

    @Test
    void acceptsExplicitPublicKey() throws Exception {
        KeyPair pair = generate();
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setPrivateKey(pem("PRIVATE KEY", pair.getPrivate().getEncoded()));
        properties.getJwt().setPublicKey(pem("PUBLIC KEY", pair.getPublic().getEncoded()));

        AuthKeyProvider provider = new AuthKeyProvider(properties);

        assertThat(provider.publicKey().getModulus()).isEqualTo(((RSAPublicKey) pair.getPublic()).getModulus());
    }

    @Test
    void rejectsGarbageKeyMaterial() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setPrivateKey("not a key at all !!!");

        assertThatThrownBy(() -> new AuthKeyProvider(properties))
                .isInstanceOf(IllegalStateException.class)
                // 错误消息只说哪项配置不对，不回显密钥内容。
                .hasMessageContaining("app.auth.jwt");
    }

    @Test
    void exposesIssuerAndAudienceFromProperties() {
        AuthProperties properties = new AuthProperties();
        properties.setIssuer("pcb-test");
        properties.setAudience("pcb-test-api");

        AuthKeyProvider provider = new AuthKeyProvider(properties);

        assertThat(provider.issuer()).isEqualTo("pcb-test");
        assertThat(provider.audience()).isEqualTo("pcb-test-api");
    }

    private static KeyPair generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String pem(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----";
    }
}
