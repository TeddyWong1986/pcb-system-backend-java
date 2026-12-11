package com.pcb.leadintelligence.settings.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 设置视图（GET /settings、PUT /settings/** 响应）。
 *
 * <p>形状与 {@code front-vue/src/types/settings.ts SettingsView} 一致：
 * <ul>
 *   <li>{@code ai.apiKeyHint} 只返回脱敏 hint（{@code ••••1234}），明文永不返回；</li>
 *   <li>两个审批开关字面 {@code true}（PRD §11），{@code false} 由 API 以 422 拒绝；</li>
 *   <li>{@code history} 最近 15 条，仅元数据。</li>
 * </ul>
 * {@code capabilityStates} 为附加字段（未配置能力在 UI 显示原因），不影响 Vue 消费。
 */
@Schema(description = "Owner 设置视图（凭据只暴露脱敏 hint）")
public record SettingsView(
        @Schema(description = "乐观锁版本（保存时回传，冲突 409）") long version,
        @Schema(description = "通用设置") GeneralView general,
        @Schema(description = "跟进设置") FollowupView followup,
        @Schema(description = "AI 设置（apiKeyHint 脱敏）") AiView ai,
        @Schema(description = "设置历史（最近 15 条）") List<HistoryEntry> history,
        @Schema(description = "能力状态（附加：未配置能力的原因）") List<CapabilityState> capabilityStates) {

    @Schema(description = "通用设置节")
    public record GeneralView(String productName) {}

    @Schema(description = "跟进设置节（审批开关锁定为 true）")
    public record FollowupView(int defaultIntervalDays, int defaultDailyLimit,
                               WorkingHours workingHours, boolean autoCreateTasks,
                               boolean requireApprovalTemplates, boolean requireApprovalAI,
                               @Schema(description = "审批开关锁定原因（PRD §11）") String approvalLocked) {}

    @Schema(description = "工作时间")
    public record WorkingHours(String start, String end, List<Integer> days, String timezone) {}

    @Schema(description = "AI 设置节（apiKeyHint 脱敏，lastTest 最近连接测试）")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AiView(String provider, String baseUrl, String apiKeyHint, String model,
                        double temperature, int maxTokens, int maxDailyRuns,
                        String dataSharing, String promptVersion, AiTestResult lastTest) {}

    @Schema(description = "AI 连接测试结果（status: CONNECTED/AUTH_FAILED/TIMEOUT/UNREACHABLE/NOT_CONFIGURED；"
            + "CONFIGURED 为 J10 旧值，仅历史记录可能出现）")
    public record AiTestResult(long at, String status, String message) {}

    @Schema(description = "设置历史条目")
    public record HistoryEntry(long at, String area, String detail, String by, long version) {}

    @Schema(description = "能力状态：state=ready/needs-credential/disabled")
    public record CapabilityState(String capability, String state, boolean enabled, boolean available) {}
}
