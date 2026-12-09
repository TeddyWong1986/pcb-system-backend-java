package com.pcb.leadintelligence.settings.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 保存结果（PUT /settings/followup、PUT /settings/ai 响应）。
 *
 * <p>{@code front-vue/src/types/settings.ts SettingsSaveResult extends SettingsView}——
 * 与 {@link SettingsView} 同构，外加 {@code changed}（本次变更的字段名列表）。
 */
@Schema(description = "设置保存结果（含 changed 字段清单）")
public record SettingsSaveResult(
        long version,
        SettingsView.GeneralView general,
        SettingsView.FollowupView followup,
        SettingsView.AiView ai,
        List<SettingsView.HistoryEntry> history,
        List<SettingsView.CapabilityState> capabilityStates,
        @Schema(description = "本次变更的字段/节") List<String> changed) {
}
