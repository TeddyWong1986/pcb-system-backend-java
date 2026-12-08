package com.pcb.leadintelligence.auth.security;

import com.nimbusds.jose.jwk.RSAKey;
import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * access JWT 的签名密钥对。
 *
 * <p>非对称签名（RS256）而不是 HMAC：公钥可以只给校验方，将来把校验拆到独立进程时不用改令牌格式。
 *
 * <p>**未配置密钥时启动即生成临时密钥对并 WARN**：这只允许出现在本地与测试。生产 profile 把
 * {@code app.auth.jwt.require-configured-key} 设为 {@code true}，缺密钥直接启动失败——否则每次重启
 * 都会让所有已签发令牌失效，多实例部署时各实例还会各签各的令牌，表现为「随机 401」。
 *
 * <p>密钥内容（私钥 PEM / 裸 Base64）只从配置读取，永不写日志。
 */
@Component
public class AuthKeyProvider {

    private static final Logger log = LoggerFactory.getLogger(AuthKeyProvider.class);

    private static final int KEY_SIZE = 2048;

    private final AuthProperties properties;

    private final RSAPrivateKey privateKey;

    private final RSAPublicKey publicKey;

    private final String keyId;

    public AuthKeyProvider(AuthProperties properties) {
        this.properties = properties;
        this.keyId = properties.getJwt().getKeyId();
        AuthProperties.Jwt jwt = properties.getJwt();
        String configuredPrivate = trimToNull(jwt.getPrivateKey());
        if (configuredPrivate == null) {
            if (jwt.isRequireConfiguredKey()) {
                throw new IllegalStateException(
                        "app.auth.jwt.private-key 未配置：生产环境必须提供固定的 RS256 私钥");
            }
            KeyPair generated = generateKeyPair();
            this.privateKey = (RSAPrivateKey) generated.getPrivate();
            this.publicKey = (RSAPublicKey) generated.getPublic();
            log.warn("app.auth.jwt.private-key 未配置，已生成临时 RS256 密钥对；重启后所有 access 令牌失效。"
                    + "仅限本地与测试使用");
            return;
        }
        this.privateKey = parsePrivateKey(configuredPrivate);
        String configuredPublic = trimToNull(jwt.getPublicKey());
        this.publicKey = configuredPublic == null
                ? derivePublicKey(this.privateKey)
                : parsePublicKey(configuredPublic);
    }

    public RSAPrivateKey privateKey() {
        return privateKey;
    }

    public RSAPublicKey publicKey() {
        return publicKey;
    }

    public String keyId() {
        return keyId;
    }

    public String issuer() {
        return properties.getIssuer();
    }

    public String audience() {
        return properties.getAudience();
    }

    /** 打包成 Nimbus JWK，供 {@code NimbusJwtEncoder} 使用（带 {@code kid}，为将来轮换预留）。 */
    public RSAKey jwk() {
        return new RSAKey.Builder(publicKey)
                .privateKey(privateKey)
                .keyID(keyId)
                .build();
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(KEY_SIZE);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 RSA 密钥生成", ex);
        }
    }

    private static RSAPrivateKey parsePrivateKey(String raw) {
        byte[] der = decodeKeyMaterial(raw);
        try {
            return (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (InvalidKeySpecException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("app.auth.jwt.private-key 不是合法的 PKCS#8 RSA 私钥", ex);
        }
    }

    private static RSAPublicKey parsePublicKey(String raw) {
        byte[] der = decodeKeyMaterial(raw);
        try {
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (InvalidKeySpecException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("app.auth.jwt.public-key 不是合法的 X.509 RSA 公钥", ex);
        }
    }

    /**
     * 只配置私钥时用模数/指数重建公钥。
     *
     * <p>这样做而不是强制配置两把钥匙：RS256 校验只需要公钥，而公钥完全由私钥决定，
     * 让运维手抄两段 Base64 只会增加写错的概率。
     */
    private static RSAPublicKey derivePublicKey(RSAPrivateKey privateKey) {
        try {
            java.security.interfaces.RSAPrivateCrtKey crt = (java.security.interfaces.RSAPrivateCrtKey) privateKey;
            java.security.spec.RSAPublicKeySpec spec =
                    new java.security.spec.RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent());
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
        } catch (ClassCastException ex) {
            throw new IllegalStateException("私钥不含 CRT 参数，无法推导公钥；请显式配置 app.auth.jwt.public-key", ex);
        } catch (InvalidKeySpecException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("由私钥推导公钥失败；请显式配置 app.auth.jwt.public-key", ex);
        }
    }

    /** 兼容 PEM（含首尾行）与裸 Base64；配置里的 {@code \n} 转义也一并还原。 */
    private static byte[] decodeKeyMaterial(String raw) {
        String normalized = raw.replace("\\n", "\n")
                .replaceAll("-----BEGIN [A-Z ]+-----", "")
                .replaceAll("-----END [A-Z ]+-----", "")
                .replaceAll("\\s", "");
        try {
            return Base64.getDecoder().decode(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("app.auth.jwt 密钥不是合法的 Base64", ex);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
