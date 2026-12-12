package com.pcb.leadintelligence.sales.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.dto.SalesPayloads;
import com.pcb.leadintelligence.sales.service.SalesService;
import com.pcb.leadintelligence.sales.support.SalesSupport;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商机端点（API-16.01）。
 *
 * <p>路径与 {@code front-vue/src/api/modules/sales.ts} 一一对应；{@code {id}} 是业务编号
 * （{@code OPP-0001}）而不是数据库主键——前端整条链路（看板、抽屉、跨页链接）都用它。
 */
@RestController
@RequestMapping("/api/v1/opportunities")
public class OpportunityController {

    private final SalesService salesService;
    private final AuthenticatedOwner owner;

    public OpportunityController(SalesService salesService, AuthenticatedOwner owner) {
        this.salesService = salesService;
        this.owner = owner;
    }

    @GetMapping
    public ApiResponse<SalesDtos.OppPage> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String includeArchived) {
        PageRequest request = PageRequest.of(page, size, SalesSupport.OPPORTUNITY_SORT.parse(sort));
        boolean withArchived = "1".equals(includeArchived) || "true".equalsIgnoreCase(includeArchived);
        return ApiResponse.success(salesService.page(owner, request, keyword, stage, currency,
                companyId, withArchived));
    }

    @GetMapping("/{id}")
    public ApiResponse<SalesDtos.OppFull> detail(@PathVariable String id) {
        return ApiResponse.success(salesService.detail(owner, id));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<SalesDtos.OppView>> create(
            @RequestBody(required = false) SalesPayloads.OpportunityCreatePayload payload) {
        SalesDtos.OppView created = salesService.create(owner, payload);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(created));
    }

    @PutMapping("/{id}")
    public ApiResponse<SalesDtos.OppFull> update(@PathVariable String id,
                                                 @RequestBody(required = false) JsonNode payload) {
        return ApiResponse.success(salesService.update(owner, id, payload));
    }
}
