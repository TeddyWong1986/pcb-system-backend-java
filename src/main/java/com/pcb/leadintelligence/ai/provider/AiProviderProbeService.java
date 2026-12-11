package com.pcb.leadintelligence.ai.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 供应商连接测试（{@code POST /settings/ai/test} 的真实探测实现，J21）。
 *
 * <p>与 J10 的「只回答配置就绪度」不同：这里**真的发一次最小请求**，把
 * CONNECTED / AUTH_FAILED / TIMEOUT / UNREACHABLE / NOT_CONFIGURED 分开。
 * 本地仿真供应商不联网，直接 CONNECTED（并明确不宣称是模型结论）。
 */
@Component
public class AiProviderProbeService {

    private static final Logger log = LoggerFactory.getLogger(AiProviderProbeService.class);

    private final OpenAiCompatibleGateway gateway;

    public AiProviderProbeService(OpenAiCompatibleGateway gateway) {
        this.gateway = gateway;
    }

    public ProbeResult probe(AiProviderConfig config) {
        if (config == null || "NONE".equals(config.provider())) {
            return new ProbeResult("NOT_CONFIGURED",
                    "AI is not configured: select a provider and save it.");
        }
        if (config.isDemo()) {
            return new ProbeResult("CONNECTED",
                    "Local demo provider is ready (rule-based, no external request).");
        }
        if (!config.isExternallyCallable()) {
            StringBuilder missing = new StringBuilder();
            if (config.baseUrl() == null || config.baseUrl().isBlank()) {
                missing.append("baseUrl ");
            }
            if (config.apiKey() == null || config.apiKey().isBlank()) {
                missing.append("apiKey ");
            }
            if (config.model() == null || config.model().isBlank()) {
                missing.append("model ");
            }
            return new ProbeResult("NOT_CONFIGURED",
                    "AI configuration is incomplete: " + missing.toString().trim() + " required.");
        }
        try {
            OpenAiCompatibleGateway.ProbeOutcome outcome = gateway.probe(config);
            return new ProbeResult("CONNECTED", outcome.message());
        } catch (AiGatewayException ex) {
            String status = switch (ex.errorKey()) {
                case AI_AUTH_FAILED -> "AUTH_FAILED";
                case AI_TIMEOUT -> "TIMEOUT";
                case AI_NOT_CONFIGURED -> "NOT_CONFIGURED";
                default -> "UNREACHABLE";
            };
            log.warn("AI 连接测试失败 status={} errorKey={}（不记录凭据）", status, ex.errorKey());
            return new ProbeResult(status, ex.getMessage());
        }
    }

    public record ProbeResult(String status, String message) {
    }
}
