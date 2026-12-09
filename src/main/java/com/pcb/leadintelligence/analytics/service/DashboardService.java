package com.pcb.leadintelligence.analytics.service;

import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Activity;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.CountryStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.CountryStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.ConversionStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.FollowupStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.FunnelStage;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.GradeStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.GradeStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.LeadsTrend;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Overview;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.PendingReplies;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.SourceStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.SourceStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.TrendPoint;
import com.pcb.leadintelligence.analytics.mapper.DashboardMapper;
import com.pcb.leadintelligence.crm.domain.LeadEnums;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dashboard 聚合口径（J08，冻结契约 §4.4）。
 *
 * <p>窗口锚定：{@code from = today0 - (days-1)*1d}、{@code prevFrom = from - days*1d}，
 * 左闭右开；时区取配置 {@code app.dashboard.owner-time-zone}（M1 无 Owner 时区列，默认 UTC，
 * 与 Mock 的浏览器本地时区在 UTC 环境下数值一致）。环比 {@code pct} 基数为 0 返回 null，不编造。
 */
@Service
public class DashboardService {

    /** 冻结的窗口天数集合（§4.4：days ∈ {7,30,90}，其它值 422）。 */
    private static final Set<Integer> WINDOW_DAYS = Set.of(7, 30, 90);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    /** Mock FUNNEL 标签与 STAGE_OF 映射（TBD-18 冻结口径，切真实后数值不跳变）。 */
    private static final List<String> FUNNEL = List.of(
            "New Lead", "Contacted", "Replied", "Qualified", "RFQ", "Quotation", "Sample", "Won");

    private static final Map<String, Integer> STAGE_OF = Map.of(
            "NEW", 0, "VERIFIED", 0, "CONTACTED", 1, "REPLIED", 2, "QUALIFIED", 3,
            "INTERESTED", 4, "QUOTATION", 5, "SAMPLE", 6, "NEGOTIATION", 6, "WON", 7);

    private static final Set<String> OFF_FUNNEL = Set.of("LOST", "NURTURE", "DO_NOT_CONTACT");

    /** 冻结的 6 个规范来源（其余来源并入 OTHER）。 */
    private static final List<String> SPEC_SOURCES = List.of(
            "GOOGLE", "CUSTOMS", "WEBSITE", "LINKEDIN", "B2B", "EXHIBITION");

    private final DashboardMapper dashboardMapper;

    private final ZoneId ownerZone;

    public DashboardService(DashboardMapper dashboardMapper,
                            @Value("${app.dashboard.owner-time-zone:UTC}") String ownerTimeZone) {
        this.dashboardMapper = dashboardMapper;
        this.ownerZone = ZoneId.of(ownerTimeZone);
    }

    /** 校验窗口天数：缺省 30，非法值 422 VALIDATION_FAILED。 */
    public int requireDays(Integer days) {
        if (days == null || days <= 0) {
            return 30;
        }
        if (!WINDOW_DAYS.contains(days)) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                    "days must be one of 7, 30, 90.");
        }
        return days;
    }

    /** 窗口边界：{@code [from, to)} 与上期 {@code [prevFrom, from)}，Owner 时区当日零点锚定。 */
    public Window window(int days) {
        LocalDate today = LocalDate.now(ownerZone);
        LocalDate fromDate = today.minusDays(days - 1);
        LocalDate prevFromDate = fromDate.minusDays(days);
        OffsetDateTime from = fromDate.atStartOfDay(ownerZone).toOffsetDateTime();
        OffsetDateTime to = from.plusDays(days);
        OffsetDateTime prevFrom = prevFromDate.atStartOfDay(ownerZone).toOffsetDateTime();
        return new Window(days, from, to, prevFrom, fromDate, today);
    }

    @Transactional(readOnly = true)
    public Overview overview(Long ownerId, int days) {
        Window window = window(days);
        Map<String, Object> companies = dashboardMapper.overviewCompanyCounts(
                ownerId, window.from(), window.to(), window.prevFrom());
        Map<String, Object> contacts = dashboardMapper.overviewContactCounts(
                ownerId, window.from(), window.to(), window.prevFrom());

        long totalCompanies = longValue(companies, "total_companies");
        long newLeads = longValue(companies, "new_leads");
        long newLeadsPrev = longValue(companies, "new_leads_prev");
        long qualifiedLeads = longValue(companies, "qualified_leads");
        long totalContacts = longValue(contacts, "total_contacts");
        long contactsNew = longValue(contacts, "contacts_new");

        return new Overview(
                days, window.from().toString(),
                totalCompanies, pct(totalCompanies, totalCompanies - newLeads),
                totalContacts, pct(totalContacts, totalContacts - contactsNew),
                newLeads, pct(newLeads, newLeadsPrev),
                qualifiedLeads, 0,
                0, null, 0, 0, null, false,
                0, null, 0,
                definitions());
    }

    @Transactional(readOnly = true)
    public LeadsTrend leadsTrend(Long ownerId, int days) {
        Window window = window(days);
        Map<String, Long> byDay = new HashMap<>();
        for (Map<String, Object> row : dashboardMapper.leadsTrendByDay(
                ownerId, ownerZone.getId(), window.from(), window.to())) {
            byDay.put(String.valueOf(row.get("d")), longValue(row, "c"));
        }
        List<TrendPoint> points = new ArrayList<>(days);
        long total = 0;
        for (LocalDate date = window.fromDate(); !date.isAfter(window.today()); date = date.plusDays(1)) {
            long count = byDay.getOrDefault(date.format(DAY), 0L);
            total += count;
            points.add(new TrendPoint(date.format(DAY), count));
        }
        return new LeadsTrend(days, points, total);
    }

    @Transactional(readOnly = true)
    public CountryStats countryStats(Long ownerId) {
        List<CountryStat> items = new ArrayList<>();
        long total = 0;
        for (Map<String, Object> row : dashboardMapper.countryStats(ownerId)) {
            CountryStat stat = new CountryStat(
                    String.valueOf(row.get("country_code")),
                    String.valueOf(row.get("country_name")),
                    longValue(row, "count"));
            items.add(stat);
            total += stat.count();
        }
        return new CountryStats(items, total);
    }

    @Transactional(readOnly = true)
    public GradeStats gradeStats(Long ownerId) {
        Map<String, Long> byGrade = new HashMap<>();
        for (Map<String, Object> row : dashboardMapper.gradeStats(ownerId)) {
            Object grade = row.get("grade");
            byGrade.put(grade == null ? "UNKNOWN" : String.valueOf(grade), longValue(row, "count"));
        }
        List<GradeStat> items = new ArrayList<>();
        for (String grade : List.of("A", "B", "C", "D", "UNKNOWN")) {
            items.add(new GradeStat(grade, byGrade.getOrDefault(grade, 0L)));
        }
        long total = items.stream().mapToLong(GradeStat::count).sum();
        return new GradeStats(items, total);
    }

    @Transactional(readOnly = true)
    public SourceStats sourceStats(Long ownerId) {
        Map<String, Long> bySource = new HashMap<>();
        for (Map<String, Object> row : dashboardMapper.sourceStats(ownerId)) {
            Object source = row.get("source");
            bySource.put(source == null ? "OTHER" : String.valueOf(source), longValue(row, "count"));
        }
        List<SourceStat> items = new ArrayList<>();
        long other = 0;
        for (String source : SPEC_SOURCES) {
            items.add(new SourceStat(source, LeadEnums.sourceLabel(source),
                    bySource.getOrDefault(source, 0L)));
        }
        for (String source : List.of("CSV_IMPORT", "MANUAL", "OTHER")) {
            other += bySource.getOrDefault(source, 0L);
        }
        items.add(new SourceStat("OTHER", "Other", other));
        long total = items.stream().mapToLong(SourceStat::count).sum();
        return new SourceStats(items, total,
                "primary source only — multi-source attribution TBD-17");
    }

    @Transactional(readOnly = true)
    public ConversionStats conversion(Long ownerId) {
        Map<String, Long> byStatus = new HashMap<>();
        long total = 0;
        for (Map<String, Object> row : dashboardMapper.statusCounts(ownerId)) {
            String status = String.valueOf(row.get("status"));
            long count = longValue(row, "count");
            byStatus.put(status, count);
            total += count;
        }
        long[] cumulative = new long[FUNNEL.size()];
        long excluded = 0;
        for (Map.Entry<String, Long> entry : byStatus.entrySet()) {
            Integer stage = STAGE_OF.get(entry.getKey());
            if (stage == null) {
                excluded += entry.getValue();
                continue;
            }
            for (int i = 0; i <= stage; i++) {
                cumulative[i] += entry.getValue();
            }
        }
        List<FunnelStage> stages = new ArrayList<>(FUNNEL.size());
        for (int i = 0; i < FUNNEL.size(); i++) {
            stages.add(new FunnelStage(FUNNEL.get(i), cumulative[i]));
        }
        return new ConversionStats(stages, excluded,
                "leadStatus -> funnel stage (TBD-18 frozen mapping)",
                "current snapshot of active companies (TBD-17)");
    }

    /** D7 空壳：任务跟进在 M3 落地，M1 只交付结构。 */
    public FollowupStats followupStats() {
        return new FollowupStats(
                List.of(), List.of(), List.of(),
                Map.of("today", 0L, "overDue", 0L, "next7", 0L));
    }

    /** D8：入站回复在 M2 落地，M1 恒 0。 */
    public PendingReplies pendingReplies() {
        return new PendingReplies(0);
    }

    @Transactional(readOnly = true)
    public List<Activity> activities(Long ownerId) {
        List<Activity> list = new ArrayList<>();
        for (Map<String, Object> row : dashboardMapper.recentCompanyEvents(ownerId)) {
            String action = String.valueOf(row.get("action"));
            String name = String.valueOf(row.get("company_name"));
            String source = String.valueOf(row.get("source"));
            String sourceLabel = source == null ? "" : LeadEnums.sourceLabel(source);
            String text;
            String route = "/crm/companies/" + row.get("entity_id");
            switch (action) {
                case "company.created" -> text = "Company added from " + sourceLabel + " · " + name;
                case "company.updated" -> text = "Company updated · " + name;
                case "company.archived" -> text = "Company archived · " + name;
                case "company.restored" -> text = "Company restored · " + name;
                default -> text = "Company changed · " + name;
            }
            long at = row.get("occurred_at") instanceof Number number
                    ? number.longValue()
                    : 0L;
            list.add(new Activity(
                    "company.archived".equals(action) ? "stop" : "company",
                    text, at, route));
        }
        return list;
    }

    /** 已交付指标的 SQL 口径文字（§4.4 definitions 冻结要求）。 */
    private Map<String, String> definitions() {
        Map<String, String> definitions = new LinkedHashMap<>();
        definitions.put("totalCompanies", "count of companies where archived_at IS NULL");
        definitions.put("totalContacts", "count of contacts where archived_at IS NULL");
        definitions.put("newLeads", "companies created in [from, to), window anchored at owner-timezone midnight");
        definitions.put("qualifiedLeads", "lead_status in {QUALIFIED, INTERESTED, QUOTATION, SAMPLE, NEGOTIATION, WON}");
        definitions.put("activeOpportunities", "not delivered in M1 — sales opportunities land in M3");
        definitions.put("emailsSent", "not delivered in M1 — SMTP outbox lands in M2");
        definitions.put("emailsDelivered", "SMTP ACCEPTED ≠ DELIVERED (EMAIL-FLOW §7) — null until reliable delivery events exist");
        definitions.put("pendingReplies", "not delivered in M1 — inbound replies land in M2");
        return definitions;
    }

    /** 环比：基数为 0 或负数时返回 null，禁止编造（§4.4 冻结）。 */
    private Double pct(long current, long base) {
        return base > 0 ? Math.round((current - base) / (double) base * 1000) / 10.0 : null;
    }

    private long longValue(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        return 0L;
    }

    /** 冻结的窗口边界。 */
    public record Window(int days, OffsetDateTime from, OffsetDateTime to,
                         OffsetDateTime prevFrom, LocalDate fromDate, LocalDate today) {
    }
}
