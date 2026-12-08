package com.pcb.leadintelligence.auth.support;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * 解析客户端 IP，用于登录限流与会话留档。
 *
 * <p>{@code X-Forwarded-For} 默认**不信任**：这个头是客户端可以随便写的，直接采信等于把限流
 * 交给攻击者——每次换一个伪造 IP 就绕过计数。只有部署者明确知道前面有反向代理时
 * （{@code app.auth.trust-forwarded-for=true}，D-M1-27 的同源 Nginx）才读它。
 *
 * <p>读的时候只取**第一段**：后面的段由中间的代理追加，客户端可以先塞一段伪造值，
 * 但 Nginx 追加的那段才是真实的，因此生产配置里应让 Nginx 覆盖而不是追加该头。
 */
@Component
public class ClientIpResolver {

    private static final String HEADER_FORWARDED_FOR = "X-Forwarded-For";

    private final AuthProperties properties;

    public ClientIpResolver(AuthProperties properties) {
        this.properties = properties;
    }

    public String resolve(HttpServletRequest request) {
        if (properties.isTrustForwardedFor()) {
            String forwarded = request.getHeader(HEADER_FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                int comma = forwarded.indexOf(',');
                String first = comma < 0 ? forwarded : forwarded.substring(0, comma);
                String trimmed = first.trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "-" : remote;
    }
}
