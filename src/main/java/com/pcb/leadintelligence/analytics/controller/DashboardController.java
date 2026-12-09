package com.pcb.leadintelligence.analytics.controller;

import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Activity;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.ConversionStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.CountryStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.FollowupStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.GradeStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.LeadsTrend;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.NotificationItem;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Overview;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.PendingReplies;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.SourceStats;
import com.pcb.leadintelligence.analytics.service.DashboardService;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Dashboard 只读聚合端点（J08，契约 §4.4 D1～D10）。
 *
 * <p>全部需要 Bearer 令牌（{@code SecurityConfiguration} 的 {@code anyRequest().authenticated()}）。
 * 响应一律走 {@link ApiResponse} 封套；未接入的指标按冻结口径返回 0/null 并写入 definitions。
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@Tag(name = "Dashboard", description = "Overview, trends, funnels and notifications")
public class DashboardController {

    private final DashboardService dashboardService;
    private final AuthenticatedOwner authenticatedOwner;

    public DashboardController(DashboardService dashboardService, AuthenticatedOwner authenticatedOwner) {
        this.dashboardService = dashboardService;
        this.authenticatedOwner = authenticatedOwner;
    }

    /** D1：{@code GET /dashboard/overview}。 */
    @GetMapping("/overview")
    @Operation(summary = "Dashboard overview counts and deltas")
    public ApiResponse<Overview> overview(
            @RequestParam(name = "days", defaultValue = "30") Integer days) {
        return ApiResponse.success(
                dashboardService.overview(authenticatedOwner.requireOwnerId(), dashboardService.requireDays(days)));
    }

    /** D2：{@code GET /dashboard/leads-trend}。 */
    @GetMapping("/leads-trend")
    @Operation(summary = "Daily new-lead trend")
    public ApiResponse<LeadsTrend> leadsTrend(
            @RequestParam(name = "days", defaultValue = "30") Integer days) {
        return ApiResponse.success(
                dashboardService.leadsTrend(authenticatedOwner.requireOwnerId(), dashboardService.requireDays(days)));
    }

    /** D3：{@code GET /dashboard/country-stats}。 */
    @GetMapping("/country-stats")
    @Operation(summary = "Companies by country")
    public ApiResponse<CountryStats> countryStats() {
        return ApiResponse.success(dashboardService.countryStats(authenticatedOwner.requireOwnerId()));
    }

    /** D4：{@code GET /dashboard/grade-stats}。 */
    @GetMapping("/grade-stats")
    @Operation(summary = "Companies by lead grade")
    public ApiResponse<GradeStats> gradeStats() {
        return ApiResponse.success(dashboardService.gradeStats(authenticatedOwner.requireOwnerId()));
    }

    /** D5：{@code GET /dashboard/source-stats}。 */
    @GetMapping("/source-stats")
    @Operation(summary = "Companies by acquisition source")
    public ApiResponse<SourceStats> sourceStats() {
        return ApiResponse.success(dashboardService.sourceStats(authenticatedOwner.requireOwnerId()));
    }

    /** D6：{@code GET /dashboard/conversion}。 */
    @GetMapping("/conversion")
    @Operation(summary = "Conversion funnel snapshot")
    public ApiResponse<ConversionStats> conversion() {
        return ApiResponse.success(dashboardService.conversion(authenticatedOwner.requireOwnerId()));
    }

    /** D7 空壳：{@code GET /dashboard/followup-stats}。 */
    @GetMapping("/followup-stats")
    @Operation(summary = "Follow-up stats (M3) — returns empty shell in M1")
    public ApiResponse<FollowupStats> followupStats() {
        return ApiResponse.success(dashboardService.followupStats());
    }

    /** D8：{@code GET /dashboard/pending-replies}。 */
    @GetMapping("/pending-replies")
    @Operation(summary = "Pending inbound replies (M2) — returns zero in M1")
    public ApiResponse<PendingReplies> pendingReplies() {
        return ApiResponse.success(dashboardService.pendingReplies());
    }

    /** D9：{@code GET /activities}。 */
    @GetMapping("/activities")
    @Operation(summary = "Recent activity feed")
    public ApiResponse<List<Activity>> activities() {
        return ApiResponse.success(dashboardService.activities(authenticatedOwner.requireOwnerId()));
    }

    /** D10：{@code GET /notifications}。 */
    @GetMapping("/notifications")
    @Operation(summary = "Notification items (M1: sources-unusable only when sources fail)")
    public ApiResponse<List<NotificationItem>> notifications() {
        return ApiResponse.success(List.of());
    }
}
