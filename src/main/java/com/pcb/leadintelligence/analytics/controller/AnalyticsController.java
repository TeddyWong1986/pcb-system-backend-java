package com.pcb.leadintelligence.analytics.controller;

import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.Conversion;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.EmailPerformance;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.MetricsCatalogue;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.SourcePerformance;
import com.pcb.leadintelligence.analytics.service.AnalyticsService;
import com.pcb.leadintelligence.analytics.service.MetricDictionary;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Analytics 扩展报表端点（J23，API-14.04）。
 *
 * <p>三个报表共用同一组查询参数：{@code days}（7/30/90/365/all）或 {@code from}+{@code to}
 * （{@code YYYY-MM-DD}，含首尾日），外加页面自己的 {@code country}/{@code source}/{@code grade}/
 * {@code accountId}。全部要求 Bearer 令牌，一律按 Owner 归属过滤，跨 Owner 不可见。
 */
@RestController
@RequestMapping("/api/v1/analytics")
@Tag(name = "Analytics", description = "Source, email and conversion analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final AuthenticatedOwner authenticatedOwner;

    public AnalyticsController(AnalyticsService analyticsService, AuthenticatedOwner authenticatedOwner) {
        this.analyticsService = analyticsService;
        this.authenticatedOwner = authenticatedOwner;
    }

    /** A1：{@code GET /analytics/source-performance}。 */
    @GetMapping("/source-performance")
    @Operation(summary = "Leads per primary source with funnel counts")
    public ApiResponse<SourcePerformance> sourcePerformance(
            @RequestParam(name = "days", required = false) String days,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "source", required = false) String source,
            @RequestParam(name = "grade", required = false) String grade) {
        return ApiResponse.success(analyticsService.sourcePerformance(
                authenticatedOwner.requireOwnerId(),
                analyticsService.scope(days, from, to, country, source, grade, null)));
    }

    /** A2：{@code GET /analytics/email-performance}。 */
    @GetMapping("/email-performance")
    @Operation(summary = "Sending results and real replies")
    public ApiResponse<EmailPerformance> emailPerformance(
            @RequestParam(name = "days", required = false) String days,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "accountId", required = false) Long accountId) {
        return ApiResponse.success(analyticsService.emailPerformance(
                authenticatedOwner.requireOwnerId(),
                analyticsService.scope(days, from, to, null, null, null, accountId)));
    }

    /** A3：{@code GET /analytics/conversion}。 */
    @GetMapping("/conversion")
    @Operation(summary = "Full funnel from new lead to won")
    public ApiResponse<Conversion> conversion(
            @RequestParam(name = "days", required = false) String days,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "source", required = false) String source,
            @RequestParam(name = "grade", required = false) String grade) {
        return ApiResponse.success(analyticsService.conversion(
                authenticatedOwner.requireOwnerId(),
                analyticsService.scope(days, from, to, country, source, grade, null)));
    }

    /** A4：{@code GET /analytics/metrics} — 统一指标字典（版本 + 条目）。 */
    @GetMapping("/metrics")
    @Operation(summary = "Metric dictionary shared by Dashboard and Analytics")
    public ApiResponse<MetricsCatalogue> metrics() {
        return ApiResponse.success(new MetricsCatalogue(
                MetricDictionary.VERSION,
                analyticsService.ownerTimeZone(),
                MetricDictionary.entries()));
    }
}
