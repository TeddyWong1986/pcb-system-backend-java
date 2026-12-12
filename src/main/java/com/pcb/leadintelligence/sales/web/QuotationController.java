package com.pcb.leadintelligence.sales.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.dto.SalesPayloads;
import com.pcb.leadintelligence.sales.service.QuotationService;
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
 * 报价端点（API-16.03 / 16.04）。
 *
 * <p>状态变更走独立的 {@code POST /quotations/{id}/status}，而不是 PUT 里的字段覆盖：
 * 「发出 / 接受 / 拒绝」是带前置条件与副作用的动作（需要发信任务或说明、
 * 会推进 RFQ 与商机阶段），当成普通字段更新会丢掉这些约束。
 */
@RestController
@RequestMapping("/api/v1/quotations")
public class QuotationController {

    private final QuotationService quotationService;
    private final AuthenticatedOwner owner;

    public QuotationController(QuotationService quotationService, AuthenticatedOwner owner) {
        this.quotationService = quotationService;
        this.owner = owner;
    }

    @GetMapping
    public ApiResponse<SalesDtos.QuotationPage> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String currency) {
        PageRequest request = PageRequest.of(page, size, SalesSupport.QUOTATION_SORT.parse(sort));
        return ApiResponse.success(quotationService.page(owner, request, keyword, status, currency));
    }

    @GetMapping("/{id}")
    public ApiResponse<SalesDtos.QuotationDetail> detail(@PathVariable String id) {
        return ApiResponse.success(quotationService.detail(owner, id));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<SalesDtos.QuotationView>> create(
            @RequestBody(required = false) SalesPayloads.QuotationCreatePayload payload) {
        SalesDtos.QuotationView created = quotationService.create(owner, payload);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(created));
    }

    @PutMapping("/{id}")
    public ApiResponse<SalesDtos.QuotationView> update(@PathVariable String id,
                                                       @RequestBody(required = false)
                                                       SalesPayloads.QuotationUpdatePayload payload) {
        return ApiResponse.success(quotationService.update(owner, id, payload));
    }

    @PostMapping("/{id}/status")
    public ApiResponse<SalesDtos.QuotationActionResult> changeStatus(
            @PathVariable String id,
            @RequestBody(required = false) SalesPayloads.QuotationStatusPayload payload) {
        return ApiResponse.success(quotationService.changeStatus(owner, id, payload));
    }
}
