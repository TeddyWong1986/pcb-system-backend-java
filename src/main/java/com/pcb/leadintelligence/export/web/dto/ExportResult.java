package com.pcb.leadintelligence.export.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * GET /api/v1/exports/{dataset} 响应（{@code front-vue/src/types/settings.ts ExportResult}）。
 *
 * <p>{@code records} 的列集合固定（数据集列白名单）；{@code note} 声明导出不含凭据。
 * CSV 文件下载走 {@code GET /api/v1/exports/{dataset}/csv}（独立响应类型 + Content-Disposition）。
 */
@Schema(description = "数据集导出结果（列白名单固定，绝不含凭据）")
public record ExportResult(
        @Schema(description = "数据集名") String dataset,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "导出列白名单（服务端固定）") List<String> columns,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "导出行（列白名单固定，空值显式 null）") List<Map<String, Object>> records,
        @Schema(description = "总行数") long total,
        @Schema(description = "说明（不含凭据/密钥）") String note) {
}
