package com.pcb.leadintelligence.leadgen.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlLogsResponse;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskStats;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskView;
import com.pcb.leadintelligence.leadgen.service.CrawlTaskQueryService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 采集任务 API（API-07.03）：列表 + 统计卡、详情、重试、取消、日志抽屉。
 *
 * <p>读取时推导实时状态与进度（status/target/progress 不以单列快照为准）；取消先置
 * cancelRequested，Worker 检查点确认后进入 CANCELLED；重试只允许 FAILED/DEAD_LETTER/CANCELLED。
 */
@RestController
@RequestMapping("/api/v1/crawl-tasks")
@Tag(name = "采集任务", description = "API-07.03 采集任务：列表/统计/详情/重试/取消/日志")
public class CrawlTaskController {

    private final CrawlTaskQueryService queryService;
    private final AuthenticatedOwner authenticatedOwner;

    public CrawlTaskController(CrawlTaskQueryService queryService, AuthenticatedOwner authenticatedOwner) {
        this.queryService = queryService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "采集任务分页列表（可选 status/sourceType 过滤）")
    public ApiResponse<List<CrawlTaskView>> list(@RequestParam(required = false) String status,
                                                @RequestParam(required = false) String sourceType,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(queryService.list(authenticatedOwner.requireOwnerId(), status, sourceType, page, size));
    }

    @GetMapping("/stats")
    @Operation(summary = "采集任务统计卡（与列表页同口径，一条分组查询）")
    public ApiResponse<CrawlTaskStats> stats() {
        return ApiResponse.success(queryService.stats(authenticatedOwner.requireOwnerId()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "采集任务详情")
    public ApiResponse<CrawlTaskView> get(@PathVariable long id) {
        CrawlTaskView view = queryService.get(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "采集任务不存在");
        }
        return ApiResponse.success(view);
    }

    @PostMapping("/{id}/retry")
    @Operation(summary = "重试（仅 FAILED/DEAD_LETTER/CANCELLED 可重排）")
    public ApiResponse<CrawlTaskView> retry(@PathVariable long id) {
        CrawlTaskView view = queryService.retry(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "采集任务不存在");
        }
        return ApiResponse.success(view);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "取消（先置 cancelRequested，Worker 检查点确认后 CANCELLED）")
    public ApiResponse<CrawlTaskView> cancel(@PathVariable long id) {
        CrawlTaskView view = queryService.cancel(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "采集任务不存在");
        }
        return ApiResponse.success(view);
    }

    @GetMapping("/{id}/logs")
    @Operation(summary = "采集日志（按尝试分组；脱敏，不写凭据/请求头）")
    public ApiResponse<CrawlLogsResponse> logs(@PathVariable long id) {
        CrawlLogsResponse response = queryService.logs(authenticatedOwner.requireOwnerId(), id);
        if (response == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "采集任务不存在");
        }
        return ApiResponse.success(response);
    }
}
