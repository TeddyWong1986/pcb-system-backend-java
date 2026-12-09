package com.pcb.leadintelligence.leadgen.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchResultRecordView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchWithTasks;
import com.pcb.leadintelligence.leadgen.service.SearchService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 搜索 API（API-07.02）。
 *
 * <p>同步返回 202 + Location，不等待采集完成；零结果是正常结果。幂等键在 Owner 范围内
 * 唯一：同键重放直接命中已有搜索（{@code replayed=true}），不产生第二条搜索，也不重跑采集。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Lead Generation", description = "API-07.02 搜索：父任务 + 每来源采集子任务")
public class SearchController {

    private final SearchService searchService;
    private final AuthenticatedOwner authenticatedOwner;

    public SearchController(SearchService searchService, AuthenticatedOwner authenticatedOwner) {
        this.searchService = searchService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @PostMapping("/search")
    @Operation(summary = "创建搜索（202 + Location；幂等键重放命中已有搜索）")
    public ResponseEntity<ApiResponse<SearchWithTasks>> create(@Valid @RequestBody SearchRequest request) {
        SearchWithTasks created = searchService.create(authenticatedOwner.requireOwnerId(), request);
        String location = "/api/v1/searches/" + created.search().id();
        return ResponseEntity.status(202)
                .location(java.net.URI.create(location))
                .body(ApiResponse.accepted(created));
    }

    @GetMapping("/search-history")
    @Operation(summary = "搜索历史（分页）")
    public ApiResponse<List<SearchView>> list(@RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(searchService.list(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "搜索详情（含采集子任务）")
    public ApiResponse<SearchWithTasks> get(@PathVariable long id) {
        SearchWithTasks view = searchService.get(authenticatedOwner.requireOwnerId(), id);
        if (view == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "搜索不存在");
        }
        return ApiResponse.success(view);
    }

    @GetMapping("/{id}/results")
    @Operation(summary = "搜索结果（跨来源按公司聚合，email=null 表示源不提供）")
    public ApiResponse<List<SearchResultRecordView>> results(@PathVariable long id) {
        return ApiResponse.success(searchService.results(authenticatedOwner.requireOwnerId(), id));
    }
}
