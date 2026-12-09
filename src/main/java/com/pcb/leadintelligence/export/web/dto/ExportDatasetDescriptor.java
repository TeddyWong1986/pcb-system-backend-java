package com.pcb.leadintelligence.export.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * GET /api/v1/export/datasets 响应：数据集目录（{@code SettingsPanel.vue} 数据集导出页）。
 *
 * <p>{@code columns} 是服务端列白名单的前 {@code UI_DISPLAY_COLUMNS} 列（UI 展示用）；
 * 完整白名单以导出结果 {@code columns} 为准——导出只允许白名单列，客户端改列名或加列
 * 不会扩大导出范围（API-CONTRACT「数据集导出」）。
 */
@Schema(description = "可导出数据集目录（列白名单由服务端决定）")
public record ExportDatasetDescriptor(
        String dataset,
        String label,
        long rowCount,
        List<String> columns,
        List<String> filterableColumns) {
}
