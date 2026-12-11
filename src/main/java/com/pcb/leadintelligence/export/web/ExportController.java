package com.pcb.leadintelligence.export.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.export.ExportDatasetRegistry;
import com.pcb.leadintelligence.export.service.ExportService;
import com.pcb.leadintelligence.export.web.dto.ExportDatasetDescriptor;
import com.pcb.leadintelligence.export.web.dto.ExportResult;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 授权导出端点（API-17）。
 *
 * <p>{@code GET /api/v1/exports/datasets} 返回数据集目录（列白名单由服务端决定）；
 * {@code GET /api/v1/exports/datasets/{dataset}} 返回 JSON 全量（当前 Vue 适配器路径）；
 * {@code GET /api/v1/exports/datasets/{dataset}/csv} 流式下载 CSV 文件
 * （UTF-8 BOM + 公式防护，Content-Disposition 独立响应类型）。
 *
 * <p>归属只从 JWT 取（{@link AuthenticatedOwner}）；导出 SQL 永远带
 * {@code WHERE owner_id = ?}，跨 Owner 访问天然被拒。筛选参数只取数据集白名单内的
 * （保持筛选语义，不扩大授权范围）。
 */
@Tag(name = "export", description = "授权数据导出（列白名单 + 流式 CSV）")
@RestController
@RequestMapping("/api/v1/exports")
public class ExportController {

    private final ExportDatasetRegistry registry;
    private final ExportService exportService;

    public ExportController(ExportDatasetRegistry registry, ExportService exportService) {
        this.registry = registry;
        this.exportService = exportService;
    }

    @Operation(summary = "可导出数据集目录（列白名单由服务端决定）")
    @GetMapping("/datasets")
    public ApiResponse<List<ExportDatasetDescriptor>> datasets(AuthenticatedOwner owner) {
        return ApiResponse.success(registry.describe(owner.requireOwnerId()));
    }

    @Operation(summary = "导出数据集为 JSON（列白名单固定，绝不含凭据）")
    @GetMapping("/datasets/{dataset}")
    public ApiResponse<ExportResult> download(AuthenticatedOwner owner,
                                 @PathVariable String dataset,
                                 @RequestParam Map<String, String> filters) {
        Long ownerId = owner.requireOwnerId();
        if (registry.columns(dataset) == null) {
            throw new BusinessException(ErrorKey.MALFORMED_REQUEST,
                    "未知数据集：" + dataset + "（已注册：" + registry.describe(ownerId)
                            .stream().map(ExportDatasetDescriptor::dataset).toList() + "）");
        }
        return ApiResponse.success(exportService.exportJson(ownerId, dataset, filters));
    }

    /**
     * front-vue 适配器别名（{@code settingsApi.exportDataset} → {@code GET /exports/{dataset}}，
     * baseURL=/api/v1）。与 {@code /datasets/{dataset}} 同一实现：列白名单、权限与审计不变。
     */
    @GetMapping("/{dataset}")
    public ApiResponse<ExportResult> downloadVueAlias(AuthenticatedOwner owner,
                                 @PathVariable String dataset,
                                 @RequestParam Map<String, String> filters) {
        return download(owner, dataset, filters);
    }

    @Operation(summary = "流式导出数据集为 CSV 文件（UTF-8 BOM、公式防护、列白名单）")
    @GetMapping("/datasets/{dataset}/csv")
    public ResponseEntity<StreamingResponseBody> downloadCsv(
            AuthenticatedOwner owner,
            @PathVariable String dataset,
            @RequestParam Map<String, String> filters) {
        Long ownerId = owner.requireOwnerId();
        if (registry.columns(dataset) == null) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "未知数据集：" + dataset);
        }
        String filename = "pcb-" + dataset + "-" + LocalDate.now() + ".csv";
        StreamingResponseBody body = out -> exportService.exportCsv(ownerId, dataset, filters, out);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(body);
    }
}
