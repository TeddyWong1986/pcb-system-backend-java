package com.pcb.leadintelligence.followup.controller;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.BulkRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.BulkResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CancelRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CompleteRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CompleteResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CreateFollowupRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupCalendar;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupListResponse;

import com.pcb.leadintelligence.followup.dto.FollowupDtos.HistoryResponse;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.PauseRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RescheduleRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.ResumeResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RuleCreateRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RulesResponse;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupTaskFull;

import com.pcb.leadintelligence.followup.dto.FollowupDtos.UpdateRuleRequest;
import com.pcb.leadintelligence.followup.service.FollowupService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 跟进中心 HTTP 入口（API-CONTRACT 跟进与任务章节；J16）。
 *
 * <p>今日/逾期/日历口径一律由服务层按 Owner 设置里的 IANA 时区计算，本层不碰时钟，
 * 也不信任浏览器传来的日期边界——只透传可选 {@code date} 覆盖（它按 Owner 时区解释整天）。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "followups", description = "跟进任务、日历、活动历史、跟进规则与停止矩阵")
public class FollowupController {

    private final FollowupService followupService;
    private final AuthenticatedOwner authenticatedOwner;

    public FollowupController(FollowupService followupService, AuthenticatedOwner authenticatedOwner) {
        this.followupService = followupService;
        this.authenticatedOwner = authenticatedOwner;
    }

    // ------------------------------------------------------------------ 任务

    @Operation(summary = "跟进任务列表（view/keyword/date/company/grade/country/rule/kind/overdue）")
    @GetMapping("/followups")
    public ApiResponse<FollowupListResponse> list(
            @RequestParam(name = "view", required = false) String view,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "date", required = false) String date,
            @RequestParam(name = "companyId", required = false) Long companyId,
            @RequestParam(name = "grade", required = false) String grade,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "ruleId", required = false) Long ruleId,
            @RequestParam(name = "kind", required = false) String kind,
            @RequestParam(name = "overdue", required = false) String overdue,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        Long ownerId = authenticatedOwner.requireOwnerId();
        return ApiResponse.success(followupService.page(ownerId, view, keyword, date, companyId,
                grade, country, ruleId, kind, overdue, page, size));
    }

    @Operation(summary = "今日任务（Owner 时区当日；含逾期与暂停）")
    @GetMapping("/followups/today")
    public ApiResponse<FollowupListResponse> today(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.success(followupService.page(authenticatedOwner.requireOwnerId(),
                "today", null, null, null, null, null, null, null, null, page, size));
    }

    @Operation(summary = "逾期任务（due_at < 今日零点，含暂停）")
    @GetMapping("/followups/overdue")
    public ApiResponse<FollowupListResponse> overdue(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.success(followupService.page(authenticatedOwner.requireOwnerId(),
                "overdue", null, null, null, null, null, null, null, null, page, size));
    }

    @Operation(summary = "任务月历（按 Owner 时区分桶）")
    @GetMapping("/followups/calendar")
    public ApiResponse<FollowupCalendar> calendar(
            @RequestParam(name = "month", required = false) String month) {
        return ApiResponse.success(followupService.calendar(authenticatedOwner.requireOwnerId(), month));
    }

    @Operation(summary = "任务详情（时间线 + 阻断原因 + 规则）")
    @GetMapping("/followups/{id}")
    public ApiResponse<FollowupTaskFull> detail(@PathVariable("id") long id) {
        return ApiResponse.success(followupService.detail(authenticatedOwner.requireOwnerId(), id));
    }

    @Operation(summary = "新建跟进任务（201）")
    @PostMapping("/followups")
    public ResponseEntity<ApiResponse<FollowupTaskFull>> create(
            @RequestBody(required = false) CreateFollowupRequest request,
            HttpServletRequest httpRequest) {
        FollowupTaskFull created = followupService.create(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), request);
        return ResponseEntity.status(201).body(ApiResponse.created(created));
    }

    @Operation(summary = "改期（open/paused）")
    @PutMapping("/followups/{id}")
    public ApiResponse<FollowupTaskFull> reschedule(@PathVariable("id") long id,
                                            @RequestBody(required = false) RescheduleRequest request,
                                            HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.reschedule(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id, request));
    }

    @Operation(summary = "完成任务（F7：仅已定义条件满足；幂等生成下一步）")
    @PostMapping("/followups/{id}/complete")
    public ApiResponse<CompleteResult> complete(@PathVariable("id") long id,
                                                @RequestBody(required = false) CompleteRequest request,
                                                HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.complete(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id, request));
    }

    @Operation(summary = "暂停任务（open → paused，原因必填）")
    @PostMapping("/followups/{id}/pause")
    public ApiResponse<FollowupTaskFull> pause(@PathVariable("id") long id,
                                       @RequestBody(required = false) PauseRequest request,
                                       HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.pause(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id, request));
    }

    @Operation(summary = "恢复任务（F4：先复检停止矩阵，逾期挪到今天）")
    @PostMapping("/followups/{id}/resume")
    public ApiResponse<ResumeResult> resume(@PathVariable("id") long id,
                                            HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.resume(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id));
    }

    @Operation(summary = "取消任务（open → cancelled，原因必填）")
    @PostMapping("/followups/{id}/cancel")
    public ApiResponse<FollowupTaskFull> cancel(@PathVariable("id") long id,
                                        @RequestBody(required = false) CancelRequest request,
                                        HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.cancel(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id, request));
    }

    @Operation(summary = "批量改期/暂停（逐条返回失败明细）")
    @PostMapping("/followups/bulk")
    public ApiResponse<BulkResult> bulk(@RequestBody(required = false) BulkRequest request,
                                        HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.bulk(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), request));
    }

    @Operation(summary = "活动历史（event 过滤 + counts 卡；Vue 走 /followup-history）")
    @GetMapping({"/followups/history", "/followup-history"})
    public ApiResponse<HistoryResponse> history(
            @RequestParam(name = "event", required = false) String event,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "ruleId", required = false) Long ruleId,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.success(followupService.history(authenticatedOwner.requireOwnerId(),
                event, keyword, ruleId, parseIso(from, "from"), parseIso(to, "to"), page, size));
    }

    // ------------------------------------------------------------------ 规则

    @Operation(summary = "跟进规则（版本化）+ 停止矩阵 + 模板选项")
    @GetMapping("/followup-rules")
    public ApiResponse<RulesResponse> rules() {
        return ApiResponse.success(followupService.rules(authenticatedOwner.requireOwnerId()));
    }

    @Operation(summary = "批量新增规则步骤（≤12，delayDays 唯一）")
    @PostMapping("/followup-rules")
    public ResponseEntity<ApiResponse<RulesResponse>> createRules(
            @RequestBody(required = false) RuleCreateRequest request,
            HttpServletRequest httpRequest) {
        RulesResponse body = followupService.createRules(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), request);
        return ResponseEntity.status(201).body(ApiResponse.created(body));
    }

    @Operation(summary = "更新规则步骤（乐观锁；day-0 不可编辑）")
    @PutMapping("/followup-rules/{id}")
    public ApiResponse<RulesResponse> updateRule(@PathVariable("id") long id,
                                                    @RequestBody(required = false) UpdateRuleRequest request,
                                                    HttpServletRequest httpRequest) {
        return ApiResponse.success(followupService.updateRule(authenticatedOwner.requireOwnerId(),
                authenticatedOwner.requireUserId(), actorLabel(), requestId(httpRequest), id, request));
    }

    @Operation(summary = "删除规则（存在未终结任务时 409）")
    @DeleteMapping("/followup-rules/{id}")
    public ApiResponse<RulesResponse> deleteRule(@PathVariable("id") long id) {
        return ApiResponse.success(followupService.deleteRule(authenticatedOwner.requireOwnerId(), id));
    }

    // ------------------------------------------------------------------ 内部

    /** 审计里的操作者展示名：单 Owner 产品里就是 "Owner"。 */
    private String actorLabel() {
        return "Owner";
    }

    private String requestId(HttpServletRequest request) {
        Object requestId = request.getAttribute("requestId");
        return requestId == null ? null : String.valueOf(requestId);
    }

    private static OffsetDateTime parseIso(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw);
        } catch (RuntimeException ex) {
            try {
                // 也接受纯日期：按 UTC 零点解释，仅用于历史过滤下界/上界
                return LocalDate.parse(raw).atStartOfDay(java.time.ZoneOffset.UTC).toOffsetDateTime();
            } catch (RuntimeException ignored) {
                throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                        field + " 需为 ISO 8601 时间或日期：" + raw,
                        ErrorDetails.of(ErrorKey.VALIDATION_FAILED.name(), Map.of("field", field)));
            }
        }
    }

    /** 未使用但保留：批量结果中失败项的状态码语义见 {@code BulkFailure}。 */
    @SuppressWarnings("unused")
    private static List<Long> emptyIds() {
        return List.of();
    }
}
