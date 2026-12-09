package com.pcb.leadintelligence.leadgen.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.ImportBatchRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.ImportBatchView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.RawImportResult;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.RawRecordView;
import com.pcb.leadintelligence.leadgen.service.RawDataService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 原始数据 API（J11，API-07.04／API-08 数据中心）：原始记录读取、单条导入、导入批次。
 *
 * <p>导入幂等五态：CREATED / LINKED_EXISTING / SENT_TO_REVIEW / ALREADY_IMPORTED /
 * ALREADY_IN_REVIEW（契约 §3 数据中心）。批次受理后逐行导入，imported 计数回写，
 * 批次页可查回逐行结果。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "原始数据", description = "API-07.04 数据中心：原始记录/单条导入/导入批次")
public class RawDataController {

    private static final String RAW_DATA_NOT_FOUND = "原始记录不存在";
    private static final String BATCH_NOT_FOUND = "导入批次不存在";

    private final RawDataService rawDataService;
    private final AuthenticatedOwner authenticatedOwner;

    public RawDataController(RawDataService rawDataService, AuthenticatedOwner authenticatedOwner) {
        this.rawDataService = rawDataService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping("/raw-data")
    @Operation(summary = "原始记录分页列表（owner 过滤，采集结果权威副本）")
    public ApiResponse<List<RawRecordView>> list(@RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(rawDataService.list(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/raw-data/{id}")
    @Operation(summary = "原始记录详情（含上游原始 JSON payload）")
    public ApiResponse<RawRecordView> get(@PathVariable long id) {
        RawRecordView view = rawDataService.get(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, RAW_DATA_NOT_FOUND);
        }
        return ApiResponse.success(view);
    }

    @PostMapping("/raw-data/{rawId}/import")
    @Operation(summary = "单条导入（幂等五态：CREATED/LINKED_EXISTING/SENT_TO_REVIEW/ALREADY_*）")
    public ApiResponse<RawImportResult> importRaw(@PathVariable long rawId,
                                                  @RequestParam(required = false) Long batchId) {
        RawImportResult result = rawDataService.importRaw(authenticatedOwner.requireOwnerId(), rawId, batchId);
        if (result == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, RAW_DATA_NOT_FOUND);
        }
        return ApiResponse.success(result);
    }

    @PostMapping("/imports")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "受理导入批次（total 受理时写入，imported 逐行回写）")
    public ApiResponse<ImportBatchView> createBatch(@RequestBody ImportBatchRequest request) {
        return ApiResponse.success(rawDataService.createBatch(authenticatedOwner.requireOwnerId(), request));
    }

    @GetMapping("/imports")
    @Operation(summary = "导入批次分页列表")
    public ApiResponse<List<ImportBatchView>> listBatches(@RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(rawDataService.listBatches(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/imports/{batchId}")
    @Operation(summary = "导入批次详情（total/imported 进度）")
    public ApiResponse<ImportBatchView> getBatch(@PathVariable long batchId) {
        ImportBatchView view = rawDataService.getBatch(authenticatedOwner.requireOwnerId(), batchId);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, BATCH_NOT_FOUND);
        }
        return ApiResponse.success(view);
    }
}
