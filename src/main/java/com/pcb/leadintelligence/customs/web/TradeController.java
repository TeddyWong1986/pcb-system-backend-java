package com.pcb.leadintelligence.customs.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.customs.dto.TradeImportPayload;
import com.pcb.leadintelligence.customs.dto.TradeImportPreviewDto;
import com.pcb.leadintelligence.customs.dto.TradeImportResultDto;
import com.pcb.leadintelligence.customs.dto.TradeLinkPayload;
import com.pcb.leadintelligence.customs.dto.TradeListQuery;
import com.pcb.leadintelligence.customs.dto.TradeRecordDetailDto;
import com.pcb.leadintelligence.customs.dto.TradeRecordDto;
import com.pcb.leadintelligence.customs.dto.TradeRecordListDto;
import com.pcb.leadintelligence.customs.service.TradeImportService;
import com.pcb.leadintelligence.customs.service.TradeService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 海关交易记录 HTTP 入口（J20 / API-09）。
 *
 * <p>全部端点要求 Bearer access 令牌；归属只从令牌取，查询永远带 {@code owner_id}。
 * 列表把 {@code stats} 与分页放在同一响应里，前端无需二次请求即可显示全量口径统计。
 */
@RestController
@RequestMapping("/api/v1/customs")
@Tag(name = "customs", description = "海关交易记录：列表、详情、人工关联、预检与导入")
public class TradeController {

    private final TradeService tradeService;
    private final TradeImportService tradeImportService;
    private final AuthenticatedOwner authenticatedOwner;

    public TradeController(TradeService tradeService, TradeImportService tradeImportService,
                           AuthenticatedOwner authenticatedOwner) {
        this.tradeService = tradeService;
        this.tradeImportService = tradeImportService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping("/records")
    @Operation(summary = "交易记录列表（筛选/排序/分页 + stats 全量口径）")
    public ApiResponse<TradeRecordListDto> list(
            @RequestParam(name = "page", required = false) Integer page,
            @RequestParam(name = "size", required = false) Integer size,
            @RequestParam(name = "sort", required = false) String sort,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "hsCode", required = false) String hsCode,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "link", required = false) String link,
            @RequestParam(name = "relevance", required = false) String relevance,
            @RequestParam(name = "companyId", required = false) Long companyId,
            @RequestParam(name = "days", required = false) Integer days) {
        TradeListQuery query = new TradeListQuery();
        query.setPage(page);
        query.setSize(size);
        query.setSort(sort);
        query.setKeyword(keyword);
        query.setHsCode(hsCode);
        query.setCountry(country);
        query.setLink(link);
        query.setRelevance(relevance);
        query.setCompanyId(companyId);
        query.setDays(days);
        return ApiResponse.success(tradeService.list(authenticatedOwner.requireOwnerId(), query));
    }

    @GetMapping("/records/{recordId}")
    @Operation(summary = "交易详情（含关联/取消关联历史）")
    public ApiResponse<TradeRecordDetailDto> detail(@PathVariable("recordId") String recordId) {
        return ApiResponse.success(
                tradeService.detail(authenticatedOwner.requireOwnerId(), recordId));
    }

    @PostMapping("/records/{recordId}/link")
    @Operation(summary = "人工关联或取消关联（companyId=null 为取消；证据必填）")
    public ApiResponse<TradeRecordDto> link(@PathVariable("recordId") String recordId,
                                            @RequestBody(required = false) TradeLinkPayload payload) {
        return ApiResponse.success(tradeService.link(authenticatedOwner, recordId, payload));
    }

    @PostMapping("/import-preview")
    @Operation(summary = "CSV 预检（逐行校验，不写库）")
    public ApiResponse<TradeImportPreviewDto> importPreview(
            @Valid @RequestBody(required = false) TradeImportPayload payload) {
        return ApiResponse.success(
                tradeImportService.preview(authenticatedOwner.requireOwnerId(), payload));
    }

    @PostMapping("/import")
    @Operation(summary = "CSV 导入（幂等；逐行预检后落库并写批次账本）")
    public ApiResponse<TradeImportResultDto> importRecords(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) TradeImportPayload payload) {
        return ApiResponse.success(
                tradeImportService.importRecords(authenticatedOwner, idempotencyKey, payload));
    }
}
