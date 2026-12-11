package com.pcb.leadintelligence.analytics.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Dashboard 聚合响应 DTO（J08，冻结契约 {@code M1-CONTRACT-FREEZE.md} §4.4 D1～D10）。
 *
 * <p>字段名与 {@code front-vue/src/types/index.ts} 一一对应，保证 Mock→真实切换后页面数值不跳变。
 * 每个 record 都是显式形状，不接受 Map 透传。
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    /** D1：{@code GET /dashboard/overview}。{@code emailsDelivered} 恒 null，必须出现在 JSON 里。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Overview(int days, String from, long totalCompanies, Double totalCompaniesDelta,
                           long totalContacts, Double totalContactsDelta, long newLeads,
                           Double newLeadsDelta, long qualifiedLeads, int activeOpportunities,
                           int emailsSent, Double emailsSentDelta, int emailsAccepted,
                           int emailsFailed, Integer emailsDelivered, boolean deliveryEventsReliable,
                           int emailsReplied, Double emailsRepliedDelta, int pendingReplies,
                           Map<String, String> definitions) {
    }

    /** D2 趋势点。 */
    public record TrendPoint(String date, long count) {
    }

    /** D2：{@code GET /dashboard/leads-trend}。 */
    public record LeadsTrend(int days, List<TrendPoint> points, long total) {
    }

    /** D3 国家行；countryName 为空时回退国家码，保证 Mock 口径一致。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CountryStat(String countryCode, String countryName, long count) {
    }

    /** D3：{@code GET /dashboard/country-stats}。 */
    public record CountryStats(List<CountryStat> items, long total) {
    }

    /** D4 等级行（grade 固定 A/B/C/D/UNKNOWN 顺序）。 */
    public record GradeStat(String grade, long count) {
    }

    /** D4：{@code GET /dashboard/grade-stats}。 */
    public record GradeStats(List<GradeStat> items, long total) {
    }

    /** D5 来源行；source 为冻结的 6 值之一或 {@code OTHER}。 */
    public record SourceStat(String source, String label, long count) {
    }

    /** D5：{@code GET /dashboard/source-stats}。 */
    public record SourceStats(List<SourceStat> items, long total, String attribution) {
    }

    /** D6 漏斗段。 */
    public record FunnelStage(String label, long count) {
    }

    /** D6：{@code GET /dashboard/conversion}。 */
    public record ConversionStats(List<FunnelStage> stages, long excluded,
                                  String mapping, String cohort) {
    }

    /** D7：{@code GET /dashboard/followup-stats} 的任务行（J17 真实聚合，与 Mock 口径一致）。 */
    public record DashboardFollowupTask(long id, long companyId, String companyName, String contact,
                                        String type, long dueAt, String grade,
                                        String countryCode) {
    }

    /** D7：{@code GET /dashboard/followup-stats}（J17 起为真实聚合，不再是空壳）。 */
    public record FollowupStats(List<DashboardFollowupTask> today, List<DashboardFollowupTask> overdue,
                                List<DashboardFollowupTask> next7,
                                Map<String, Long> counts) {
    }

    /** D8：{@code GET /dashboard/pending-replies}。 */
    public record PendingReplies(long count) {
    }

    /** D9 活动流行（{@code at} 为 epoch 毫秒，与 Mock 一致）。 */
    public record Activity(String type, String text, long at, String route) {
    }

    /** D10 通知项。 */
    public record NotificationItem(long id, String kind, long count, String title,
                                   String sub, String route, String tone) {
    }
}
