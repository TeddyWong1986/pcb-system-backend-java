package com.pcb.leadintelligence.sales.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.dto.SalesPayloads;
import com.pcb.leadintelligence.sales.service.RfqService;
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
 * RFQ 端点（API-16.02）。
 *
 * <p>{@code GET /rfqs/prefill} 是 Inbox 到询价的入口：只用规则化抽取给出候选值，
 * 不写库；真正落库发生在 {@code POST /rfqs}，并在此刻完成「同邮件唯一」与
 * 「邮件标记已处理」两件事。
 */
@RestController
@RequestMapping("/api/v1/rfqs")
public class RfqController {

    private final RfqService rfqService;
    private final AuthenticatedOwner owner;

    public RfqController(RfqService rfqService, AuthenticatedOwner owner) {
        this.rfqService = rfqService;
        this.owner = owner;
    }

    @GetMapping
    public ApiResponse<SalesDtos.RfqPage> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String companyId) {
        PageRequest request = PageRequest.of(page, size, SalesSupport.RFQ_SORT.parse(sort));
        return ApiResponse.success(rfqService.page(owner, request, keyword, status, companyId));
    }

    /** 从入站邮件预填（不落库）。 */
    @GetMapping("/prefill")
    public ApiResponse<SalesDtos.RfqPrefill> prefill(
            @RequestParam(required = false) String fromEmail) {
        return ApiResponse.success(rfqService.prefill(owner, fromEmail));
    }

    @GetMapping("/{id}")
    public ApiResponse<SalesDtos.RfqDetail> detail(@PathVariable String id) {
        return ApiResponse.success(rfqService.detail(owner, id));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<SalesDtos.RfqView>> create(
            @RequestBody(required = false) SalesPayloads.RfqCreatePayload payload) {
        SalesDtos.RfqView created = rfqService.create(owner, payload);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(created));
    }

    @PutMapping("/{id}")
    public ApiResponse<SalesDtos.RfqDetail> update(@PathVariable String id,
                                                   @RequestBody(required = false)
                                                   SalesPayloads.RfqUpdatePayload payload) {
        return ApiResponse.success(rfqService.update(owner, id, payload));
    }
}
