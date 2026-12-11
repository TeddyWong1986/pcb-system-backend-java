package com.pcb.leadintelligence.customs.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.customs.dto.CompanyTradePageDto;
import com.pcb.leadintelligence.customs.dto.TradeListQuery;
import com.pcb.leadintelligence.customs.service.TradeService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公司详情页「交易」Tab 的读取入口（J20 / API-09.03）。
 *
 * <p>挂在公司资源下而不是 {@code /customs/records?companyId=} 复用列表接口，是为了让
 * 「公司不存在」明确返回 404——列表接口在同样条件下只会返回空页，前端会误读成
 * 「这家公司没有交易记录」。
 */
@RestController
@RequestMapping("/api/v1/companies")
@Tag(name = "customs", description = "公司交易 Tab")
public class CompanyTradeController {

    private final TradeService tradeService;
    private final AuthenticatedOwner authenticatedOwner;

    public CompanyTradeController(TradeService tradeService, AuthenticatedOwner authenticatedOwner) {
        this.tradeService = tradeService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping("/{companyId}/trade-records")
    @Operation(summary = "公司交易记录（分页 + 按币种汇总，父公司不存在 404）")
    public ApiResponse<CompanyTradePageDto> tradeRecords(
            @PathVariable("companyId") String companyId,
            @RequestParam(name = "page", required = false) Integer page,
            @RequestParam(name = "size", required = false) Integer size,
            @RequestParam(name = "sort", required = false) String sort,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "hsCode", required = false) String hsCode,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "link", required = false) String link,
            @RequestParam(name = "relevance", required = false) String relevance,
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
        query.setDays(days);
        return ApiResponse.success(
                tradeService.byCompany(authenticatedOwner.requireOwnerId(), companyId, query));
    }
}
