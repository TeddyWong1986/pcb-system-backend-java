package com.pcb.leadintelligence.settings.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * PUT /api/v1/settings/general 请求载荷（{@code types/settings.ts GeneralSettingsPayload}）。
 */
@Schema(description = "通用设置节保存载荷（乐观锁）")
public record GeneralSaveRequest(
        @Schema(description = "产品名称", required = true)
        String productName,
        @Schema(description = "乐观锁版本号", required = true)
        long version) {
}
