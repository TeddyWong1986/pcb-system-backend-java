package com.pcb.leadintelligence.leadgen.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceConfigRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceEnabledRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceTestResponse;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceView;
import com.pcb.leadintelligence.leadgen.service.SourceService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 数据源配置 API（API-07.01）。
 *
 * <p>能力标签（IMPLEMENTED/CONFIGURED/CONNECTED/VERIFIED/NOT_CONFIGURED/BLOCKED）
 * 由配置与试连/运行证据推导（DATA-SOURCE.md §2）；凭据只写不回显，读取只回末 4 位 hint。
 */
@RestController
@RequestMapping("/api/v1/sources")
@Tag(name = "数据源", description = "API-07.01 数据源配置：能力标签、配置保存、试连、启停")
public class SourceController {

    private final SourceService sourceService;
    private final AuthenticatedOwner authenticatedOwner;

    public SourceController(SourceService sourceService, AuthenticatedOwner authenticatedOwner) {
        this.sourceService = sourceService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "数据源列表（能力标签 + 任务数）")
    public ApiResponse<List<SourceView>> list(@RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(sourceService.list(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "数据源详情")
    public ApiResponse<SourceView> get(@PathVariable long id) {
        SourceView view = sourceService.get(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "数据源不存在");
        }
        return ApiResponse.success(view);
    }

    @PostMapping
    @Operation(summary = "新增数据源（credential 只写不回显）")
    public ResponseEntity<ApiResponse<SourceView>> create(@Valid @RequestBody SourceConfigRequest request) {
        return ResponseEntity.status(201)
                .body(ApiResponse.created(sourceService.create(authenticatedOwner.requireOwnerId(), request)));
    }

    @PutMapping("/{id}/config")
    @Operation(summary = "保存数据源配置（upsert：不存在则创建；credential 为空保留已存凭据）")
    public ApiResponse<SourceView> saveConfig(@PathVariable long id,
                                             @Valid @RequestBody SourceConfigRequest request) {
        SourceView view = sourceService.saveConfig(authenticatedOwner.requireOwnerId(), id, request);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "数据源不存在");
        }
        return ApiResponse.success(view);
    }

    @PostMapping("/{id}/test")
    @Operation(summary = "试连（只写状态与计数，不回显凭据）")
    public ApiResponse<SourceTestResponse> test(@PathVariable long id) {
        SourceTestResponse response = sourceService.testConnection(authenticatedOwner.requireOwnerId(), id);
        if (response == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "数据源不存在");
        }
        return ApiResponse.success(response);
    }

    @PutMapping("/{id}/enabled")
    @Operation(summary = "启用/停用数据源（配置保存）")
    public ApiResponse<SourceView> setEnabled(@PathVariable long id,
                                             @RequestBody SourceEnabledRequest request) {
        SourceView view = sourceService.setEnabled(authenticatedOwner.requireOwnerId(), id, request);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "数据源不存在");
        }
        return ApiResponse.success(view);
    }
}
