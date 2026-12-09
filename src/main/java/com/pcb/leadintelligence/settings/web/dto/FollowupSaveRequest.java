package com.pcb.leadintelligence.settings.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * PUT /api/v1/settings/followup 请求载荷（{@code types/settings.ts FollowupSettingsPayload}）。
 *
 * <p>{@code requireApprovalTemplates}/{@code requireApprovalAI} 可为 null（不修改）；
 * 非 null 且为 false → 422（PRD §11：人工审批不可关闭）。
 */
@Schema(description = "跟进设置节保存载荷（审批开关锁死为 true）")
public record FollowupSaveRequest(
        @Schema(description = "默认跟进间隔天数（≥1）", required = true)
        int defaultIntervalDays,
        @Schema(description = "每日跟进上限（≥1）", required = true)
        int defaultDailyLimit,
        @Schema(description = "是否自动创建任务", required = true)
        boolean autoCreateTasks,
        @Schema(description = "工作时间", required = true)
        WorkingHours workingHours,
        @Schema(description = "模板审批开关（不可为 false）", nullable = true)
        Boolean requireApprovalTemplates,
        @Schema(description = "AI 审批开关（不可为 false）", nullable = true)
        Boolean requireApprovalAI,
        @Schema(description = "乐观锁版本号", required = true)
        long version) {

    @Schema(description = "工作时间段")
    public record WorkingHours(String start, String end, java.util.List<Integer> days, String timezone) {}
}
