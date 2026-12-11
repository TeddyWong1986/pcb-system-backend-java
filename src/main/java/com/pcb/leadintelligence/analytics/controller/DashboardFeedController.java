package com.pcb.leadintelligence.analytics.controller;

import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Activity;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.NotificationItem;
import com.pcb.leadintelligence.analytics.service.DashboardService;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Dashboard 侧栏端点（J17 修正契约路径）：{@code GET /activities} 与 {@code GET /notifications}
 * 是顶层路径（API-CONTRACT §Dashboard 行：{@code /dashboard/*}、{@code /activities}、
 * {@code /notifications}），J08 误挂在 /dashboard 前缀下导致 Vue 真实 API 模式 404，
 * J17 迁回顶层。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Dashboard feed", description = "Activity feed and header notifications")
public class DashboardFeedController {

    private final DashboardService dashboardService;
    private final AuthenticatedOwner authenticatedOwner;

    public DashboardFeedController(DashboardService dashboardService,
                                   AuthenticatedOwner authenticatedOwner) {
        this.dashboardService = dashboardService;
        this.authenticatedOwner = authenticatedOwner;
    }

    /** D9：{@code GET /activities}。 */
    @GetMapping("/activities")
    @Operation(summary = "Recent activity feed (companies, emails, replies)")
    public ApiResponse<List<Activity>> activities() {
        return ApiResponse.success(dashboardService.activities(authenticatedOwner.requireOwnerId()));
    }

    /** D10：{@code GET /notifications}。 */
    @GetMapping("/notifications")
    @Operation(summary = "Header notifications (pending replies, overdue follow-ups)")
    public ApiResponse<List<NotificationItem>> notifications() {
        return ApiResponse.success(
                dashboardService.notifications(authenticatedOwner.requireOwnerId()));
    }
}
