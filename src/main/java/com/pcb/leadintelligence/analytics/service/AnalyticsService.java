package com.pcb.leadintelligence.analytics.service;

import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.AccountRow;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.Conversion;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.EmailPerformance;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.FunnelStage;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.GradeRow;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.OffFunnel;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.SourcePerformance;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.SourceRow;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.TemplateRow;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.Tracking;
import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.TrendBucket;
import com.pcb.leadintelligence.analytics.mapper.AnalyticsMapper;
import com.pcb.leadintelligence.crm.domain.LeadEnums;
import com.pcb.leadintelligence.leadgen.service.SourceService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Analytics 扩展报表（J23，API-14.04）：来源表现、邮件表现、转化漏斗。
 *
 * <p>统一口径（与 J17 Dashboard 共用同一份指标字典 {@link MetricDictionary}）：
 * <ul>
 *   <li><b>时间窗口</b>：{@code days ∈ {7,30,90,365,all}} 或 {@code from}/{@code to}（含首尾日），
 *       边界按 Owner 时区当日零点锚定，区间左闭右开；{@code all} 表示不设上下界。</li>
 *   <li><b>归档口径</b>：公司一律 {@code archived_at IS NULL}；邮件作业/收件/抑制没有归档列，
 *       按时间窗口计数。</li>
 *   <li><b>空分母</b>：比率在分母为 0 时返回 {@code null}（页面显示「—」），绝不返回 0%。</li>
 *   <li><b>重复事件</b>：公司级「已联系 / 已回复」用 EXISTS 或分组聚合判定，同一公司多封
 *       受理邮件、多封入站回复都不会放大计数；入站表 {@code (owner_id, message_id)} 唯一。</li>
 *   <li><b>回复归属</b>：入站消息没有账号列（IMAP 按账号同步由 J14 交付），因此归属到
 *       「该公司最近一封已受理发信」的账号；无可归属账号的回复只进总计，不进账号行。</li>
 * </ul>
 */
@Service
public class AnalyticsService {

    /** 允许的窗口天数（与 Vue AnalyticsFilterBar 的预设一致）。 */
    private static final Set<Integer> WINDOW_DAYS = Set.of(7, 30, 90, 365);

    /** 来源行的固定顺序（Mock T17 顺序）；前 6 个即使 0 线索也显示（能力列）。 */
    private static final List<String> ALWAYS_SHOWN = List.of(
            "GOOGLE", "CUSTOMS", "LINKEDIN", "WEBSITE", "B2B", "EXHIBITION");

    private static final List<String> SOURCE_ORDER = List.of(
            "GOOGLE", "CUSTOMS", "LINKEDIN", "WEBSITE", "B2B", "EXHIBITION", "CSV_IMPORT", "MANUAL");

    /** Analytics 漏斗段标签（Mock T17；与 Dashboard D6 的标签不同，页面各自冻结）。 */
    private static final List<String> FUNNEL = List.of(
            "Leads", "Contacted", "Replied", "Qualified", "RFQ", "Quotation",
            "Sample / Negotiation", "Won");

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    private final AnalyticsMapper mapper;

    private final SourceService sourceService;

    private final ZoneId ownerZone;

    public AnalyticsService(AnalyticsMapper mapper,
                            SourceService sourceService,
                            @Value("${app.dashboard.owner-time-zone:UTC}") String ownerTimeZone) {
        this.mapper = mapper;
        this.sourceService = sourceService;
        this.ownerZone = ZoneId.of(ownerTimeZone);
    }

    public String metricsVersion() {
        return MetricDictionary.VERSION;
    }

    /** 报表使用的 Owner 时区（与 Dashboard 同一配置项，避免两套时区漂移）。 */
    public String ownerTimeZone() {
        return ownerZone.getId();
    }

    // ------------------------------------------------------------------
    // 查询范围
    // ------------------------------------------------------------------

    /**
     * 解析并校验报表范围。非法 days / from-to 顺序 / 枚举值一律 422 VALIDATION_FAILED。
     *
     * @param days      {@code 7/30/90/365/all}，缺省 90
     * @param from      {@code YYYY-MM-DD}（含）
     * @param to        {@code YYYY-MM-DD}（含）
     * @param accountId 邮件页的账号筛选
     */
    public Scope scope(String days, String from, String to, String country,
                       String source, String grade, Long accountId) {
        LocalDate today = LocalDate.now(ownerZone);
        OffsetDateTime fromTs;
        OffsetDateTime toTs;
        if (notBlank(from) || notBlank(to)) {
            LocalDate fromDate = parseDate(from, "from");
            LocalDate toDate = parseDate(to, "to");
            if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
                throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                        "from must not be after to.");
            }
            fromTs = fromDate == null ? null : fromDate.atStartOfDay(ownerZone).toOffsetDateTime();
            toTs = toDate == null ? null : toDate.plusDays(1).atStartOfDay(ownerZone).toOffsetDateTime();
        } else {
            String raw = notBlank(days) ? days.trim() : "90";
            if ("all".equalsIgnoreCase(raw)) {
                fromTs = null;
                toTs = null;
            } else {
                int parsed;
                try {
                    parsed = Integer.parseInt(raw);
                } catch (NumberFormatException ex) {
                    throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                            "days must be one of 7, 30, 90, 365, all.");
                }
                if (!WINDOW_DAYS.contains(parsed)) {
                    throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                            "days must be one of 7, 30, 90, 365, all.");
                }
                fromTs = today.minusDays(parsed - 1L).atStartOfDay(ownerZone).toOffsetDateTime();
                toTs = today.plusDays(1).atStartOfDay(ownerZone).toOffsetDateTime();
            }
        }
        return new Scope(fromTs, toTs,
                blankToNull(country), requireSource(source), requireGrade(grade), accountId);
    }

    // ------------------------------------------------------------------
    // 来源表现
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public SourcePerformance sourcePerformance(long ownerId, Scope scope) {
        Map<String, Map<String, Object>> bySource = new HashMap<>();
        for (Map<String, Object> row : mapper.sourceCohortCounts(ownerId, scope.from(), scope.to(),
                scope.country(), scope.source(), scope.grade())) {
            bySource.put(String.valueOf(row.get("source")), row);
        }
        Map<String, String> capabilities = sourceService.capabilitiesByType(ownerId);

        List<SourceRow> rows = new ArrayList<>();
        long total = 0;
        long unattributed = longValue(bySource.get("OTHER"), "leads");
        for (String source : SOURCE_ORDER) {
            Map<String, Object> row = bySource.get(source);
            long leads = row == null ? 0 : longValue(row, "leads");
            if (leads == 0 && !ALWAYS_SHOWN.contains(source)) {
                continue;
            }
            long won = row == null ? 0 : longValue(row, "won");
            rows.add(new SourceRow(
                    source,
                    LeadEnums.sourceLabel(source),
                    capabilities.get(source),
                    leads,
                    row == null ? 0 : longValue(row, "qualified"),
                    row == null ? 0 : longValue(row, "contacted"),
                    row == null ? 0 : longValue(row, "replied"),
                    row == null ? 0 : longValue(row, "opportunities"),
                    won,
                    leads == 0 ? null : round1(won / (double) leads)));
            total += leads;
        }
        String attribution = "Primary source only — one company counts for one source, "
                + "so rows sum to total (multi-source attribution TBD-17). "
                + "Companies with no source are excluded from rows: " + unattributed + ".";
        return new SourcePerformance(rows, total, attribution,
                "Live backend aggregation — no demo fixtures", MetricDictionary.VERSION);
    }

    // ------------------------------------------------------------------
    // 邮件表现
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public EmailPerformance emailPerformance(long ownerId, Scope scope) {
        Map<String, Object> totals = mapper.emailTotals(ownerId, scope.from(), scope.to(), scope.accountId());
        Map<String, Object> suppressions = mapper.suppressionCounts(ownerId, scope.from(), scope.to());

        Map<Long, Long> repliesByAccount = new LinkedHashMap<>();
        long unattributedReplies = 0;
        for (Map<String, Object> row : mapper.replyAttribution(ownerId, scope.from(), scope.to())) {
            Object key = row.get("account_id");
            long count = longValue(row, "replies");
            if (key == null) {
                unattributedReplies += count;
            } else {
                repliesByAccount.merge(((Number) key).longValue(), count, Long::sum);
            }
        }
        long replies;
        if (scope.accountId() == null) {
            replies = unattributedReplies + repliesByAccount.values().stream().mapToLong(Long::longValue).sum();
        } else {
            replies = repliesByAccount.getOrDefault(scope.accountId(), 0L);
        }

        List<Map<String, Object>> dailySent = mapper.dailySent(
                ownerId, scope.from(), scope.to(), scope.accountId(), ownerZone.getId());
        List<Map<String, Object>> dailyReplies = mapper.dailyReplies(
                ownerId, scope.from(), scope.to(), scope.accountId(), ownerZone.getId());
        Trend trend = buildTrend(scope, dailySent, dailyReplies);

        List<TemplateRow> byTemplate = new ArrayList<>();
        for (Map<String, Object> row : mapper.byTemplate(ownerId, scope.from(), scope.to(), scope.accountId())) {
            long accepted = longValue(row, "accepted");
            long templateReplies = longValue(row, "replies");
            byTemplate.add(new TemplateRow(
                    ((Number) row.get("id")).longValue(),
                    String.valueOf(row.get("name")),
                    longValue(row, "sent"),
                    accepted,
                    templateReplies,
                    accepted == 0 ? null : round1(templateReplies / (double) accepted)));
        }

        Map<Long, Map<String, Object>> jobsByAccount = new HashMap<>();
        for (Map<String, Object> row : mapper.byAccountJobs(ownerId, scope.from(), scope.to(), scope.accountId())) {
            jobsByAccount.put(((Number) row.get("account_id")).longValue(), row);
        }
        List<AccountRow> byAccount = new ArrayList<>();
        for (Map<String, Object> account : mapper.accounts(ownerId, scope.accountId())) {
            long id = ((Number) account.get("id")).longValue();
            Map<String, Object> job = jobsByAccount.get(id);
            long accepted = job == null ? 0 : longValue(job, "accepted");
            long accountReplies = repliesByAccount.getOrDefault(id, 0L);
            byAccount.add(new AccountRow(
                    id,
                    String.valueOf(account.get("email_address")),
                    job == null ? 0 : longValue(job, "sent"),
                    accepted,
                    job == null ? 0 : longValue(job, "failed"),
                    accountReplies,
                    accepted == 0 ? null : round1(accountReplies / (double) accepted)));
        }

        long sent = longValue(totals, "sent");
        long accepted = longValue(totals, "accepted");
        long failed = longValue(totals, "failed");
        long unknown = longValue(totals, "unknown");

        return new EmailPerformance(
                sent, accepted, failed, unknown,
                longValue(suppressions, "bounced"), replies, 0,
                longValue(suppressions, "unsubscribed"),
                accepted == 0 ? null : round1(replies / (double) accepted),
                null, null, null,
                new Tracking(false, false, false,
                        "No reliable delivery / open / click events are configured — shown as N/A "
                                + "(EMAIL-FLOW §7, TBD-13/14)"),
                trend.buckets(), trend.step(), byTemplate, byAccount,
                definition(),
                MetricDictionary.VERSION);
    }

    private String definition() {
        return "Reply rate = inbound replies ÷ emails accepted by SMTP in the period; "
                + "sent = attempted sends (ACCEPTED/FAILED/UNKNOWN), queued or blocked never counted; "
                + "auto-replies are not classified before J14 (IMAP parsing), so autoReplies stays 0 "
                + "and replies include every inbound message; bounced = BOUNCED suppressions added in the period.";
    }

    /** 日序列 → day/week/month 桶。步长与 Mock T17 一致：>120 天用 30 天、>35 天用 7 天。 */
    private Trend buildTrend(Scope scope, List<Map<String, Object>> sentRows,
                             List<Map<String, Object>> replyRows) {
        Map<String, long[]> byDay = new TreeMap<>();
        for (Map<String, Object> row : sentRows) {
            long[] cell = byDay.computeIfAbsent(String.valueOf(row.get("d")), key -> new long[3]);
            cell[0] = longValue(row, "sent");
            cell[1] = longValue(row, "accepted");
        }
        for (Map<String, Object> row : replyRows) {
            long[] cell = byDay.computeIfAbsent(String.valueOf(row.get("d")), key -> new long[3]);
            cell[2] = longValue(row, "replies");
        }

        LocalDate startDay;
        if (scope.from() != null) {
            startDay = scope.from().atZoneSameInstant(ownerZone).toLocalDate();
        } else if (!byDay.isEmpty()) {
            startDay = LocalDate.parse(byDay.keySet().iterator().next());
        } else {
            startDay = LocalDate.now(ownerZone);
        }
        long endMs = scope.to() != null ? scope.to().toInstant().toEpochMilli()
                : System.currentTimeMillis() + 1;
        long startMs = startDay.atStartOfDay(ownerZone).toInstant().toEpochMilli();
        long span = endMs - startMs;
        int stepDays = span > 120L * 86_400_000L ? 30 : span > 35L * 86_400_000L ? 7 : 1;

        List<TrendBucket> buckets = new ArrayList<>();
        LocalDate cursor = startDay;
        while (cursor.atStartOfDay(ownerZone).toInstant().toEpochMilli() < endMs && buckets.size() < 400) {
            long sent = 0;
            long accepted = 0;
            long replies = 0;
            for (int i = 0; i < stepDays; i++) {
                long[] cell = byDay.get(cursor.plusDays(i).format(DAY));
                if (cell != null) {
                    sent += cell[0];
                    accepted += cell[1];
                    replies += cell[2];
                }
            }
            buckets.add(new TrendBucket(
                    cursor.atStartOfDay(ownerZone).toInstant().toEpochMilli(),
                    cursor.format(DateTimeFormatter.ofPattern("MM-dd")),
                    sent, accepted, replies));
            cursor = cursor.plusDays(stepDays);
        }
        String step = stepDays == 1 ? "day" : stepDays == 7 ? "week" : "month";
        return new Trend(buckets, step);
    }

    // ------------------------------------------------------------------
    // 转化漏斗
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Conversion conversion(long ownerId, Scope scope) {
        Map<String, Object> funnel = mapper.conversionFunnel(ownerId, scope.from(), scope.to(),
                scope.country(), scope.source(), scope.grade());

        List<FunnelStage> stages = new ArrayList<>(FUNNEL.size());
        long first = longValue(funnel, "s0");
        long previous = 0;
        for (int i = 0; i < FUNNEL.size(); i++) {
            long count = longValue(funnel, "s" + i);
            Double fromPrev = i == 0 || previous == 0 ? null : round1(count / (double) previous);
            Double fromTop = i == 0 || first == 0 ? null : round1(count / (double) first);
            stages.add(new FunnelStage(FUNNEL.get(i), count, fromPrev, fromTop));
            previous = count;
        }

        List<OffFunnel> off = List.of(
                new OffFunnel("LOST", longValue(funnel, "off_lost")),
                new OffFunnel("NURTURE", longValue(funnel, "off_nurture")),
                new OffFunnel("DO_NOT_CONTACT", longValue(funnel, "off_do_not_contact")));

        Map<String, Map<String, Object>> byGradeRows = new HashMap<>();
        for (Map<String, Object> row : mapper.conversionByGrade(ownerId, scope.from(), scope.to(),
                scope.country(), scope.source(), scope.grade())) {
            Object grade = row.get("grade");
            byGradeRows.put(grade == null ? "UNKNOWN" : String.valueOf(grade), row);
        }
        List<GradeRow> byGrade = new ArrayList<>(5);
        for (String grade : List.of("A", "B", "C", "D", "UNKNOWN")) {
            Map<String, Object> row = byGradeRows.get(grade);
            byGrade.add(new GradeRow(
                    "UNKNOWN".equals(grade) ? "Unknown" : grade,
                    row == null ? 0 : longValue(row, "leads"),
                    row == null ? 0 : longValue(row, "won")));
        }

        return new Conversion(stages, off, byGrade,
                "Stage reached = highest of lead status, real email events and opportunity stage "
                        + "(Analytics funnel mapping, TBD-18 aligned)",
                "Companies created in the selected period, archived companies excluded (cohort TBD-17)",
                MetricDictionary.VERSION);
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private static LocalDate parseDate(String value, String field) {
        if (!notBlank(value)) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim(), DAY);
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, field + " must be YYYY-MM-DD.");
        }
    }

    private static String requireSource(String source) {
        String value = blankToNull(source);
        if (value != null && !LeadEnums.SOURCES.contains(value)) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "source is not a known SourceType.");
        }
        return value;
    }

    private static String requireGrade(String grade) {
        String value = blankToNull(grade);
        if (value == null) {
            return null;
        }
        String upper = value.toUpperCase(java.util.Locale.ROOT);
        if (!"UNKNOWN".equals(upper) && !LeadEnums.LEAD_GRADES.contains(upper)) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "grade must be A, B, C, D or UNKNOWN.");
        }
        return upper;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return notBlank(value) ? value.trim() : null;
    }

    private static long longValue(Map<String, Object> row, String key) {
        if (row == null) {
            return 0L;
        }
        Object value = row.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }

    /** 比率统一保留 1 位小数（百分数，与 Mock round1 一致）。 */
    private static double round1(double value) {
        return Math.round(value * 1000) / 10.0;
    }

    /**
     * 报表范围。{@code from}/{@code to} 为 null 表示该侧不限（{@code days=all}）。
     */
    public record Scope(OffsetDateTime from, OffsetDateTime to, String country,
                        String source, String grade, Long accountId) {
    }

    private record Trend(List<TrendBucket> buckets, String step) {
    }
}
