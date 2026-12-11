package com.pcb.leadintelligence.ai.provider;

import com.pcb.leadintelligence.ai.config.AiProperties;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Map;

/**
 * 用户可填 base URL 的 SSRF 守卫（SECURITY.md §8）。
 *
 * <p>规则：必须是 https（除非显式允许明文，用于本地测试）；不允许带用户信息或片段；
 * 解析后的每个地址都不能是回环、内网、链路本地或云元数据地址。
 *
 * <p>已知限制：校验与真正连接之间存在 DNS 重绑定窗口。当前实现按「每次连接前解析一次 +
 * 拒绝内网地址」降低风险；生产应再配合出站代理/白名单（TBD-22）。
 */
@Component
public class AiUrlGuard {

    private final AiProperties properties;

    public AiUrlGuard(AiProperties properties) {
        this.properties = properties;
    }

    /** 归一化并校验 base URL；返回去掉尾部斜杠的值（不含 /chat/completions）。 */
    public String verify(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_NOT_CONFIGURED,
                    "AI base URL is not configured.", Map.of("capability", "baseUrl"));
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw unsafe("AI base URL is not a valid URI.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean https = "https".equals(scheme);
        if (!https && !("http".equals(scheme) && properties.isAllowInsecureBaseUrl())) {
            throw unsafe("AI base URL must use https.");
        }
        if (uri.getUserInfo() != null || uri.getFragment() != null) {
            throw unsafe("AI base URL must not contain credentials or fragments.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw unsafe("AI base URL has no host.");
        }
        if (properties.isSsrfGuardEnabled()) {
            verifyHost(uri.getHost());
        }
        String normalized = baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private void verifyHost(String host) {
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                        || address.isMulticastAddress()) {
                    throw unsafe("AI base URL resolves to a private or local address.");
                }
                byte[] raw = address.getAddress();
                // 云元数据地址 169.254.169.254 属于链路本地，单独点名便于排查。
                if (raw.length == 4 && (raw[0] & 0xff) == 169 && (raw[1] & 0xff) == 254) {
                    throw unsafe("AI base URL resolves to a metadata address.");
                }
            }
        } catch (UnknownHostException ex) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "AI base URL host cannot be resolved.", Map.of("cause", "DNS"));
        }
    }

    private AiGatewayException unsafe(String message) {
        return new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR, message, Map.of("cause", "SSRF_GUARD"));
    }
}
