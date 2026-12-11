package com.pcb.leadintelligence.ai.provider;

/**
 * 一次 AI 调用的供应商配置快照（凭据在调用前从加密库解密，只存在于内存）。
 *
 * @param provider    NONE / DEMO_FIXTURE / OPENAI_COMPATIBLE / AZURE_OPENAI / OTHER
 * @param baseUrl     外部供应商的 API 根地址（https；本地测试可配置放行 http）
 * @param apiKey      明文密钥；只在构造请求头时使用，不落日志
 * @param model       模型名
 * @param temperature 采样温度
 * @param maxTokens   单次输出 token 上限
 */
public record AiProviderConfig(String provider, String baseUrl, String apiKey, String model,
                               double temperature, int maxTokens) {

    public boolean isDemo() {
        return "DEMO_FIXTURE".equals(provider);
    }

    /** 是否具备真实外发条件（供应商、地址、密钥、模型齐全）。 */
    public boolean isExternallyCallable() {
        return !isDemo() && "NONE".equals(provider) == false
                && baseUrl != null && !baseUrl.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && model != null && !model.isBlank();
    }
}
