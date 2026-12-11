package com.pcb.leadintelligence.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.ai.config.AiProperties;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.InterruptedIOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容供应商网关（J21）。
 *
 * <p>只做三件事：拼请求、读响应、把失败归类成冻结错误键。**不**在这里决定重试：
 * AI 建议不是幂等业务动作，重试由用户显式发起（Q-24 的人工确认口径）。
 *
 * <p>超时预算来自 {@link AiProperties#getReadTimeout()}，超时即 {@code AI_TIMEOUT}；
 * 401/403 是 {@code AI_AUTH_FAILED}（换密钥才能恢复）；其余 5xx/坏 JSON 是
 * {@code AI_UPSTREAM_ERROR}（可重试或人工复核）。
 */
@Component
public class OpenAiCompatibleGateway {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleGateway.class);

    private final AiProperties properties;
    private final AiUrlGuard urlGuard;
    private final ObjectMapper objectMapper;
    private final RestClient client;

    public OpenAiCompatibleGateway(AiProperties properties, AiUrlGuard urlGuard, ObjectMapper objectMapper) {
        this.properties = properties;
        this.urlGuard = urlGuard;
        this.objectMapper = objectMapper;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(properties.getReadTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /** 连通性探测：发一条最小请求，验证地址、密钥与模型都能被供应商接受。 */
    public ProbeOutcome probe(AiProviderConfig config) {
        complete(config, "You are a connectivity probe. Reply with {\"ok\":true}.",
                "Return exactly {\"ok\":true}.", 16);
        return new ProbeOutcome(true, "Provider accepted the credentials and model.");
    }

    /** 请求一次 JSON 输出；返回值是供应商给出的原始文本（已去掉 Markdown 代码围栏）。 */
    public String completeJson(AiProviderConfig config, String systemPrompt, String userPrompt) {
        return complete(config, systemPrompt, userPrompt, config.maxTokens());
    }

    private String complete(AiProviderConfig config, String systemPrompt, String userPrompt, int maxTokens) {
        if (config.baseUrl() == null || config.baseUrl().isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_NOT_CONFIGURED,
                    "AI base URL is not configured.", Map.of("capability", "baseUrl"));
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_NOT_CONFIGURED,
                    "AI API key is not configured.", Map.of("capability", "apiKey"));
        }
        if (config.model() == null || config.model().isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_NOT_CONFIGURED,
                    "AI model is not configured.", Map.of("capability", "model"));
        }
        String base = urlGuard.verify(config.baseUrl());
        String endpoint = base.endsWith("/chat/completions") ? base : base + "/chat/completions";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));
        body.put("temperature", Math.max(0d, Math.min(1d, config.temperature())));
        body.put("max_tokens", maxTokens);
        body.put("response_format", Map.of("type", "json_object"));

        String payload;
        try {
            payload = objectMapper.writeValueAsString(body);
        } catch (Exception ex) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR, "Unable to build the provider request.");
        }

        long started = System.nanoTime();
        String raw;
        try {
            raw = client.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if ("AZURE_OPENAI".equals(config.provider())) {
                            headers.set("api-key", config.apiKey());
                        } else {
                            headers.setBearerAuth(config.apiKey());
                        }
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .body(payload)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            long cost = elapsedMs(started);
            if (status == 401 || status == 403) {
                throw new AiGatewayException(ErrorKey.AI_AUTH_FAILED,
                        "The AI provider rejected the configured API key (HTTP " + status + ").",
                        Map.of("upstreamStatus", status, "durationMs", cost));
            }
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "The AI provider returned HTTP " + status + ".",
                    Map.of("upstreamStatus", status, "durationMs", cost));
        } catch (ResourceAccessException ex) {
            long cost = elapsedMs(started);
            if (isTimeout(ex)) {
                throw new AiGatewayException(ErrorKey.AI_TIMEOUT,
                        "The AI provider did not respond within the configured timeout.",
                        Map.of("timeoutMs", properties.getReadTimeout().toMillis(), "durationMs", cost));
            }
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "The AI provider is unreachable.", Map.of("cause", "CONNECT", "durationMs", cost));
        }

        if (raw == null || raw.isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR, "The AI provider returned an empty response.");
        }
        if (raw.length() > properties.getMaxResponseBytes()) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "The AI provider response exceeds the configured size limit.",
                    Map.of("maxResponseBytes", properties.getMaxResponseBytes()));
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (Exception ex) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "The AI provider response is not valid JSON.");
        }
        String content = root.path("choices").path(0).path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new AiGatewayException(ErrorKey.AI_UPSTREAM_ERROR,
                    "The AI provider response has no message content.");
        }
        log.info("AI 上游调用完成 provider={} model={} durationMs={}（不记 prompt/凭据）",
                config.provider(), config.model(), elapsedMs(started));
        return stripFence(content.trim());
    }

    private static String stripFence(String content) {
        if (!content.startsWith("```")) {
            return content;
        }
        int firstNewline = content.indexOf('\n');
        if (firstNewline < 0) {
            return content;
        }
        String withoutOpen = content.substring(firstNewline + 1);
        int closing = withoutOpen.lastIndexOf("```");
        return (closing >= 0 ? withoutOpen.substring(0, closing) : withoutOpen).trim();
    }

    private static boolean isTimeout(Throwable throwable) {
        Throwable cursor = throwable;
        int guard = 0;
        while (cursor != null && guard++ < 12) {
            if (cursor instanceof java.net.SocketTimeoutException
                    || cursor instanceof java.net.http.HttpTimeoutException
                    || (cursor instanceof InterruptedIOException && !(cursor instanceof java.io.CharConversionException))) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static long elapsedMs(long startedNanos) {
        return Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
    }

    /** 探测成功结果（失败走异常，由设置服务翻译成 AUTH_FAILED/TIMEOUT/UNREACHABLE）。 */
    public record ProbeOutcome(boolean connected, String message) {
    }
}
