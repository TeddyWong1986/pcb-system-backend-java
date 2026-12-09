package com.pcb.leadintelligence.settings.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * PUT /api/v1/settings/ai 请求载荷（{@code types/settings.ts AiSettingsPayload}）。
 *
 * <p>{@code apiKey} 只写：非空 → 加密保存；null/空 → 不动已存凭据。响应永不回显。
 */
@Schema(description = "AI 设置节保存载荷（apiKey 只写；乐观锁）")
public record AiSaveRequest(
        @Schema(description = "供应商：NONE/DEMO_FIXTURE/OPENAI_COMPATIBLE/AZURE_OPENAI/OTHER", required = true)
        String provider,
        @Schema(description = "Base URL（null = 不改）", nullable = true)
        String baseUrl,
        @Schema(description = "API Key（只写；null/空 = 不改已存凭据）", nullable = true)
        String apiKey,
        @Schema(description = "模型（null = 不改）", nullable = true)
        String model,
        @Schema(description = "温度（0～2）", required = true)
        double temperature,
        @Schema(description = "最大 token（≥1）", required = true)
        int maxTokens,
        @Schema(description = "每日运行上限（≥1）", required = true)
        int maxDailyRuns,
        @Schema(description = "乐观锁版本号", required = true)
        long version) {
}
