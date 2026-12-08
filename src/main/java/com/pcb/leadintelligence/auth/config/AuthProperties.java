package com.pcb.leadintelligence.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 认证与会话配置（前缀 {@code app.auth}）。
 *
 * <p>默认值全部对齐冻结契约 {@code contracts/openapi/pcb-v1.yaml} 与
 * {@code api-integration/API-CONTRACT.md} §2：access 令牌 10 分钟、refresh 空闲 7 天 / 绝对 30 天、
 * refresh cookie 为 {@code HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth} 且不带 Domain。
 *
 * <p>用 {@code Duration} 而不是毫秒数：配置里直接写 {@code 10m}、{@code 7d}，读的人不用做除法，
 * 也不会把「秒」和「毫秒」写错一位（这类错位会让令牌有效期差 1000 倍，且测试很难发现）。
 */
@ConfigurationProperties(prefix = "app.auth")
public class AuthProperties {

    /** 令牌签发者，写入 {@code iss} 并参与校验。 */
    private String issuer = "pcb-lead-intelligence";

    /** 令牌受众，写入 {@code aud} 并参与校验；换受众后旧令牌立即失效。 */
    private String audience = "pcb-api";

    /**
     * 是否信任 {@code X-Forwarded-For} 的第一段作为客户端 IP。
     *
     * <p>默认关闭：这个头由客户端随便写，只有在本服务**确定**前面有反向代理（D-M1-27 的同源
     * Nginx）时才该打开。打开后仍只取第一段——后面的段可以被伪造追加。
     * 关着的时候限流按 {@code remoteAddr} 计数，多用户会共享同一个桶，安全但偏严。
     */
    private boolean trustForwardedFor = false;

    private final AccessToken accessToken = new AccessToken();

    private final Refresh refresh = new Refresh();

    private final Jwt jwt = new Jwt();

    private final Cookies cookies = new Cookies();

    private final Csrf csrf = new Csrf();

    private final LoginLimit loginLimit = new LoginLimit();

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }

    public boolean isTrustForwardedFor() {
        return trustForwardedFor;
    }

    public void setTrustForwardedFor(boolean trustForwardedFor) {
        this.trustForwardedFor = trustForwardedFor;
    }

    public AccessToken getAccessToken() {
        return accessToken;
    }

    public Refresh getRefresh() {
        return refresh;
    }

    public Jwt getJwt() {
        return jwt;
    }

    public Cookies getCookies() {
        return cookies;
    }

    public Csrf getCsrf() {
        return csrf;
    }

    public LoginLimit getLoginLimit() {
        return loginLimit;
    }

    /** access 令牌：短时、无状态、只在 Vue 内存中保存。 */
    public static class AccessToken {

        private Duration ttl = Duration.ofMinutes(10);

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }
    }

    /** refresh 令牌：只在 cookie 中，服务端只存摘要，可轮换。 */
    public static class Refresh {

        /** 空闲过期：每次刷新顺延。 */
        private Duration idleTtl = Duration.ofDays(7);

        /** 绝对过期：刷新不顺延，到时必须重新登录。 */
        private Duration absoluteTtl = Duration.ofDays(30);

        /**
         * 上一枚摘要的容忍窗口。多标签页并发刷新时，落败的请求在窗口内仍可被识别为「撞车」
         * 而不是「重放」，从而避免误撤销整个会话。
         */
        private Duration raceWindow = Duration.ofSeconds(30);

        private String cookieName = "pcb_refresh";

        public Duration getIdleTtl() {
            return idleTtl;
        }

        public void setIdleTtl(Duration idleTtl) {
            this.idleTtl = idleTtl;
        }

        public Duration getAbsoluteTtl() {
            return absoluteTtl;
        }

        public void setAbsoluteTtl(Duration absoluteTtl) {
            this.absoluteTtl = absoluteTtl;
        }

        public Duration getRaceWindow() {
            return raceWindow;
        }

        public void setRaceWindow(Duration raceWindow) {
            this.raceWindow = raceWindow;
        }

        public String getCookieName() {
            return cookieName;
        }

        public void setCookieName(String cookieName) {
            this.cookieName = cookieName;
        }
    }

    /** RS256 签名密钥。未配置时启动生成临时密钥对（仅限本地/测试）。 */
    public static class Jwt {

        /** PEM 或裸 Base64 的 PKCS#8 私钥；换行可用 {@code \n} 转义。 */
        private String privateKey;

        /** PEM 或裸 Base64 的 X.509 公钥；缺省时从私钥推导。 */
        private String publicKey;

        /** 写入 JWT header 的 {@code kid}，为将来轮换密钥预留。 */
        private String keyId = "k1";

        /**
         * 为 {@code true} 时缺少配置密钥直接启动失败。生产 profile 打开，
         * 避免重启后令牌全部失效、或不同实例各签各的令牌。
         */
        private boolean requireConfiguredKey = false;

        public String getPrivateKey() {
            return privateKey;
        }

        public void setPrivateKey(String privateKey) {
            this.privateKey = privateKey;
        }

        public String getPublicKey() {
            return publicKey;
        }

        public void setPublicKey(String publicKey) {
            this.publicKey = publicKey;
        }

        public String getKeyId() {
            return keyId;
        }

        public void setKeyId(String keyId) {
            this.keyId = keyId;
        }

        public boolean isRequireConfiguredKey() {
            return requireConfiguredKey;
        }

        public void setRequireConfiguredKey(boolean requireConfiguredKey) {
            this.requireConfiguredKey = requireConfiguredKey;
        }
    }

    /** Cookie 属性；{@code Secure} 在本地 HTTP 调试时可关掉。 */
    public static class Cookies {

        private boolean secure = true;

        private String sameSite = "Strict";

        private String path = "/api/v1/auth";

        public boolean isSecure() {
            return secure;
        }

        public void setSecure(boolean secure) {
            this.secure = secure;
        }

        public String getSameSite() {
            return sameSite;
        }

        public void setSameSite(String sameSite) {
            this.sameSite = sameSite;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }

    /** 双提交 CSRF：cookie 存令牌，前端从响应体拿到同一个值再放进请求头。 */
    public static class Csrf {

        private String headerName = "X-CSRF-Token";

        private String cookieName = "pcb_csrf";

        private Duration tokenTtl = Duration.ofHours(2);

        /**
         * 允许的浏览器来源（如 {@code https://pcb.example.com}）。为空时只做「Origin 与 Host 同源」
         * 判定；配置后额外要求 Origin 命中列表。反向代理改了 Host 时用它兜底。
         */
        private List<String> allowedOrigins = new ArrayList<>();

        public String getHeaderName() {
            return headerName;
        }

        public void setHeaderName(String headerName) {
            this.headerName = headerName;
        }

        public String getCookieName() {
            return cookieName;
        }

        public void setCookieName(String cookieName) {
            this.cookieName = cookieName;
        }

        public Duration getTokenTtl() {
            return tokenTtl;
        }

        public void setTokenTtl(Duration tokenTtl) {
            this.tokenTtl = tokenTtl;
        }

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }

    /** 登录失败限流：只保护 {@code POST /auth/login}，其他端点不参与。 */
    public static class LoginLimit {

        private boolean enabled = true;

        private int maxAttempts = 5;

        private Duration window = Duration.ofMinutes(15);

        private Duration block = Duration.ofMinutes(15);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }

        public Duration getBlock() {
            return block;
        }

        public void setBlock(Duration block) {
            this.block = block;
        }
    }
}
