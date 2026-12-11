package com.pcb.leadintelligence.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * AI 外发配置（前缀 {@code app.ai}）。
 *
 * <p>SECURITY.md §8/§9：外部 AI 调用必须有超时、速率与响应大小限制，并对用户可填的
 * base URL 做 SSRF 校验。这里的值都能用环境变量覆盖；默认值面向本地与测试。
 */
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {

    /** 建立连接的超时。 */
    private Duration connectTimeout = Duration.ofSeconds(3);

    /** 读取响应的超时。Q-24 的「超时」状态以它为唯一预算，超出即 {@code AI_TIMEOUT}。 */
    private Duration readTimeout = Duration.ofSeconds(20);

    /** 响应体上限（字节）；超过直接判为上游错误，避免被超大响应拖垮。 */
    private int maxResponseBytes = 256 * 1024;

    /**
     * 允许 {@code http://} 的 base URL。仅本地与测试打开；生产保持 false，
     * 避免凭据与公司资料走明文。
     */
    private boolean allowInsecureBaseUrl = false;

    /**
     * SSRF 防护：解析 base URL 主机，拒绝回环、内网、链路本地与云元数据地址。
     * 本地仿真测试可关闭（服务端仍只连 127.0.0.1 的测试桩）。
     */
    private boolean ssrfGuardEnabled = true;

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public boolean isAllowInsecureBaseUrl() {
        return allowInsecureBaseUrl;
    }

    public void setAllowInsecureBaseUrl(boolean allowInsecureBaseUrl) {
        this.allowInsecureBaseUrl = allowInsecureBaseUrl;
    }

    public boolean isSsrfGuardEnabled() {
        return ssrfGuardEnabled;
    }

    public void setSsrfGuardEnabled(boolean ssrfGuardEnabled) {
        this.ssrfGuardEnabled = ssrfGuardEnabled;
    }
}
