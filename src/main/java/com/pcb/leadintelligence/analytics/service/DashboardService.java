package com.pcb.leadintelligence.analytics.service;

import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Activity;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.CountryStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.CountryStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.ConversionStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.DashboardFollowupTask;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.FollowupStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.FunnelStage;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.GradeStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.GradeStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.LeadsTrend;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.NotificationItem;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.Overview;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.PendingReplies;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.SourceStat;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.SourceStats;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos.TrendPoint;
import com.pcb.leadintelligence.analytics.mapper.DashboardMapper;
import com.pcb.leadintelligence.crm.domain.LeadEnums;
import com.pcb.leadintelligence.email.mapper.EmailInboxMessageMapper;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper.DashboardBucket;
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
import java.util.Comparator;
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

    private final FollowupTaskMapper followupTaskMapper;

    private final EmailInboxMessageMapper inboxMapper;

    private final ZoneId ownerZone;

    public DashboardService(DashboardMapper dashboardMapper,
                            FollowupTaskMapper followupTaskMapper,
                            EmailInboxMessageMapper inboxMapper,
                            @Value("${app.dashboard.owner-time-zone:UTC}") String ownerTimeZone) {
        this.dashboardMapper = dashboardMapper;
        this.followupTaskMapper = followupTaskMapper;
        this.inboxMapper = inboxMapper;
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
        Map<String, Object> emails = dashboardMapper.emailOverviewCounts(
                ownerId, window.from(), window.to(), window.prevFrom());
        Map<String, Object> inbox = dashboardMapper.inboxOverviewCounts(
                ownerId, window.from(), window.to(), window.prevFrom());

        long totalCompanies = longValue(companies, "total_companies");
        long newLeads = longValue(companies, "new_leads");
        long newLeadsPrev = longValue(companies, "new_leads_prev");
        long qualifiedLeads = longValue(companies, "qualified_leads");
        long totalContacts = longValue(contacts, "total_contacts");
        long contactsNew = longValue(contacts, "contacts_new");

        // J17 冻结口径（EMAIL-FLOW §5 三分法）：
        // sent = 已尝试投递（ACCEPTED/FAILED/UNKNOWN）；accepted = ACCEPTED；
        // failed = FAILED + UNKNOWN（未知结果不得计入成功，也不得静默丢弃）；
        // replied = 窗口内收到入站回复；pendingReplies = 当前未处理快照。
        long emailsSent = longValue(emails, "sent");
        long emailsSentPrev = longValue(emails, "sent_prev");
        long emailsAccepted = longValue(emails, "accepted");
        long emailsFailed = longValue(emails, "failed") + longValue(emails, "unknown");
        long emailsReplied = longValue(inbox, "replied");
        long emailsRepliedPrev = longValue(inbox, "replied_prev");
        long pendingReplies = longValue(inbox, "unhandled");

        return new Overview(
                days, window.from().toString(),
                totalCompanies, pct(totalCompanies, totalCompanies - newLeads),
                totalContacts, pct(totalContacts, totalContacts - contactsNew),
                newLeads, pct(newLeads, newLeadsPrev),
                qualifiedLeads, 0,
                (int) emailsSent, pct(emailsSent, emailsSentPrev),
                (int) emailsAccepted, (int) emailsFailed, null, false,
                (int) emailsReplied, pct(emailsReplied, emailsRepliedPrev),
                (int) pendingReplies,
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

    /** J17：跟进统计三个桶（口径与 Mock 一致：today=[today0, today0+1d)、overdue=[0, today0)、
     * next7=[today0+1d, today0+8d) 不含今日；overdue 列表按到期倒序输出，与 Mock 一致）。 */
    @Transactional(readOnly = true)
    public FollowupStats followupStats(Long ownerId) {
        LocalDate today = LocalDate.now(ownerZone);
        OffsetDateTime from = today.atStartOfDay(ownerZone).toOffsetDateTime();
        OffsetDateTime to = from.plusDays(1);
        OffsetDateTime next7End = to.plusDays(7);
        DashboardBucket bucket = followupTaskMapper.dashboardBuckets(ownerId, from, to, next7End);
        List<DashboardFollowupTask> todayTasks = new ArrayList<>();
        List<DashboardFollowupTask> overdueTasks = new ArrayList<>();
        List<DashboardFollowupTask> next7Tasks = new ArrayList<>();
        for (FollowupTaskMapper.DashboardTaskRow row : followupTaskMapper.dashboardBucketRows(
                ownerId, from, to, next7End)) {
            DashboardFollowupTask task = toDashboardTask(row);
            switch (bucketTag(row)) {
                case "today" -> todayTasks.add(task);
                case "overdue" -> overdueTasks.add(task);
                default -> next7Tasks.add(task);
            }
        }
        java.util.Collections.reverse(overdueTasks);
        return new FollowupStats(
                todayTasks, overdueTasks, next7Tasks,
                Map.of("today", (long) todayTasks.size(),
                        "overdue", (long) overdueTasks.size(),
                        "next7", (long) next7Tasks.size()));
    }

    /** J17：未处理回复 = email_inbox_messages.status = 'UNHANDLED' 快照计数。 */
    public PendingReplies pendingReplies(Long ownerId) {
        return new PendingReplies(inboxMapper.countUnhandled(ownerId));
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
        // J17：邮件侧活动（出站已尝试投递 + 入站回复），与 Mock 口径一致。
        for (Map<String, Object> row : dashboardMapper.recentEmailEvents(ownerId)) {
            String company = String.valueOf(row.get("company_name"));
            String status = String.valueOf(row.get("status"));
            long at = row.get("occurred_at") instanceof Number number
                    ? number.longValue()
                    : 0L;
            if ("ACCEPTED".equals(status)) {
                list.add(new Activity("email", "Email accepted by SMTP · " + company,
                        at, "/email/sent"));
            } else {
                list.add(new Activity("stop", "Email send failed · " + company,
                        at, "/email/sent"));
            }
        }
        for (Map<String, Object> row : dashboardMapper.recentInboxEvents(ownerId)) {
            String fromEmail = String.valueOf(row.get("from_email"));
            long at = row.get("occurred_at") instanceof Number number
                    ? number.longValue()
                    : 0L;
            list.add(new Activity("reply",
                    "Reply received — pending manual handling · " + fromEmail,
                    at, "/email/inbox"));
        }
        list.sort(Comparator.comparingLong(Activity::at).reversed());
        return list.size() > 8 ? list.subList(0, 8) : list;
    }

    /** J17：头部通知（SOURCES_UNUSABLE 依赖 M2 来源能力表，M3 不交付；其余两类真实计数）。 */
    @Transactional(readOnly = true)
    public List<NotificationItem> notifications(Long ownerId) {
        List<NotificationItem> items = new ArrayList<>();
        long pending = Math.toIntExact(inboxMapper.countUnhandled(ownerId));
        if (pending > 0) {
            items.add(new NotificationItem(1, "PENDING_REPLIES", pending,
                    pending + " unhandled reply" + (pending > 1 ? "s" : ""),
                    "Email inbox", "/email/inbox", "warning"));
        }
        LocalDate today = LocalDate.now(ownerZone);
        OffsetDateTime from = today.atStartOfDay(ownerZone).toOffsetDateTime();
        DashboardBucket bucket = followupTaskMapper.dashboardBuckets(
                ownerId, from, from.plusDays(1), from.plusDays(8));
        if (bucket.overdue() > 0) {
            items.add(new NotificationItem(2, "OVERDUE_FOLLOWUPS", bucket.overdue(),
                    bucket.overdue() + " follow-up" + (bucket.overdue() > 1 ? "s" : "") + " overdue",
                    "Follow-up", "/followup/overdue", "info"));
        }
        return items;
    }

    private static DashboardFollowupTask toDashboardTask(FollowupTaskMapper.DashboardTaskRow row) {
        return new DashboardFollowupTask(
                row.id(), row.companyId(), row.companyName(), row.contactName(),
                row.kind(), row.dueAt() == null ? 0L
                        : row.dueAt().toInstant().toEpochMilli(),
                row.leadGrade(), row.countryCode());
    }

    /** dashboardBucketRows 的桶标签（today / overdue / next7）。 */
    private static String bucketTag(FollowupTaskMapper.DashboardTaskRow row) {
        return String.valueOf(row.bucket());
    }

    /** 已交付指标的 SQL 口径文字（§4.4 definitions 冻结要求）。 */
    private Map<String, String> definitions() {
        Map<String, String> definitions = new LinkedHashMap<>();
        definitions.put("totalCompanies", "count of companies where archived_at IS NULL");
        definitions.put("totalContacts", "count of contacts where archived_at IS NULL");
        definitions.put("newLeads", "companies created in [from, to), window anchored at owner-timezone midnight");
        definitions.put("qualifiedLeads", "lead_status in {QUALIFIED, INTERESTED, QUOTATION, SAMPLE, NEGOTIATION, WON}");
        definitions.put("activeOpportunities", "not delivered in M3 — sales opportunities land in M4");
        definitions.put("emailsSent", "email_send_jobs with status in {ACCEPTED, FAILED, UNKNOWN} created in [from, to) — attempted sends only; QUEUED/SENDING/BLOCKED/PAUSED/CANCELLED excluded");
        definitions.put("emailsDelivered", "SMTP ACCEPTED ≠ DELIVERED (EMAIL-FLOW §7) — null until reliable delivery events exist");
        definitions.put("emailsReplied", "email_inbox_messages received in [from, to)");
        definitions.put("pendingReplies", "email_inbox_messages with status UNHANDLED (current snapshot)");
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
