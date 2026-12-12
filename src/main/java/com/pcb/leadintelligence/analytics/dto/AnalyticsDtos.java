package com.pcb.leadintelligence.analytics.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Analytics 扩展报表响应 DTO（J23，API-14.04）。
 *
 * <p>字段名与 {@code front-vue/src/types/analytics.ts} 一一对应；所有可空指标显式输出
 * {@code null}（空分母 = 未知，禁止编造 0%），因此每个 record 标 {@link JsonInclude.Include#ALWAYS}：
 * 全局配置是 {@code non_null}，若不加注解，{@code replyRate}/{@code capability} 这类
 * 「空分母」「未配置来源」字段会直接消失，Vue 无法区分「未知」和「没有这个字段」。
 */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    /** 来源行；{@code capability} 为 null 表示该来源没有配置（用户手工导入）。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SourceRow(String source, String label, String capability,
                            long leads, long qualified, long contacted, long replied,
                            long opportunities, long won, Double conversionRate) {
    }

    /** {@code GET /analytics/source-performance}。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SourcePerformance(List<SourceRow> rows, long total, String attribution,
                                    String demo, String metricsVersion) {
    }

    /** 邮件趋势桶；{@code from} 为桶起点 epoch 毫秒，{@code label} 为 MM-DD。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TrendBucket(long from, String label, long sent, long accepted, long replies) {
    }

    /** 按模板行；{@code replyRate} 在 accepted = 0 时为 null。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TemplateRow(long id, String name, long sent, long accepted, long replies,
                              Double replyRate) {
    }

    /** 按发信账号行；{@code replyRate} 在 accepted = 0 时为 null。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AccountRow(long id, String email, long sent, long accepted, long failed,
                             long replies, Double replyRate) {
    }

    /** 跟踪能力：交付/打开/点击本轮无可靠事件，恒 false + note 说明原因。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Tracking(boolean delivery, boolean open, boolean click, String note) {
    }

    /** {@code GET /analytics/email-performance}。{@code delivered/opened/clicked} 恒 null。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record EmailPerformance(long sent, long accepted, long failed, long unknown,
                                   long bounced, long replies, long autoReplies, long unsubscribes,
                                   Double replyRate, Long delivered, Long opened, Long clicked,
                                   Tracking tracking, List<TrendBucket> trend, String step,
                                   List<TemplateRow> byTemplate, List<AccountRow> byAccount,
                                   String definition, String metricsVersion) {
    }

    /** 漏斗段；{@code fromPrev} 在上一段为 0 时为 null，{@code fromTop} 在首段为 0 时为 null。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record FunnelStage(String label, long count, Double fromPrev, Double fromTop) {
    }

    /** 离漏斗状态计数。 */
    public record OffFunnel(String status, long count) {
    }

    /** 按等级行；{@code grade} 为 A/B/C/D/Unknown。 */
    public record GradeRow(String grade, long leads, long won) {
    }

    /** {@code GET /analytics/conversion}。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Conversion(List<FunnelStage> stages, List<OffFunnel> off, List<GradeRow> byGrade,
                             String mapping, String cohort, String metricsVersion) {
    }

    /** 指标字典条目：分子/分母/时间边界/归档口径/下钻全部冻结在文本里，可回溯。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MetricEntry(String key, String group, String numerator, String denominator,
                              String timeBoundary, String archived, String drilldown, String note) {
    }

    /** {@code GET /analytics/metrics}：统一指标字典（版本 + 时区 + 条目）。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MetricsCatalogue(String version, String timeZone, List<MetricEntry> entries) {
    }
}
