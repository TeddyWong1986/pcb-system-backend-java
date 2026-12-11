package com.pcb.leadintelligence.followup.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.email.domain.EmailSuppression;
import com.pcb.leadintelligence.email.domain.EmailTemplate;
import com.pcb.leadintelligence.email.mapper.EmailSuppressionMapper;
import com.pcb.leadintelligence.email.mapper.EmailTemplateMapper;
import com.pcb.leadintelligence.followup.domain.FollowupRule;
import com.pcb.leadintelligence.followup.domain.FollowupTaskHistory;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.BulkFailure;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.BulkRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.BulkResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CalendarDayCell;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RuleHistory;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CancelRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CompleteRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CompleteResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.CreateFollowupRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.EventCounts;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupCalendar;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupListResponse;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupRuleView;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.HistoryItem;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.HistoryResponse;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.NextView;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.PauseRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RescheduleRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.ResumeResult;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RuleCreateRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RuleStepRequest;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RuleView;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.RulesResponse;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.Stats;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.StopCondition;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.FollowupTaskFull;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.TaskView;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.TemplateOption;
import com.pcb.leadintelligence.followup.dto.FollowupDtos.UpdateRuleRequest;
import com.pcb.leadintelligence.followup.mapper.FollowupRuleMapper;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskHistoryMapper;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskHistoryMapper.ActionCount;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskHistoryMapper.HistoryRow;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper.CalendarRow;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper.SendJobRow;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper.StatsRow;
import com.pcb.leadintelligence.followup.mapper.FollowupTaskMapper.TaskRow;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.settings.domain.OwnerSetting;
import com.pcb.leadintelligence.settings.mapper.OwnerSettingMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 跟进服务（J16）。
 *
 * <p>职责：
 * <ol>
 *   <li>跟进规则版本化（12 步上限、delayDays 唯一、day-0 不可编辑、删除受未终结任务约束）；</li>
 *   <li>Owner 时区口径：今日/逾期/日历一律按 {@code owner_settings.followup.workingHours.timezone}
 *       （默认 {@code Asia/Shanghai}）换算，DST 由 {@link ZoneId} 规则解析（春季跳变的
 *       不存在时刻按 {@code atZone} 顺延，秋季重复时刻取首个）；</li>
 *   <li>「仅在已定义条件满足时」完成任务并生成下一步，幂等（部分唯一索引
 *       {@code uk_followup_open_rule} 保证重复操作只留一个下一任务）；</li>
 *   <li>回复/退订/退信停止矩阵、恢复复检、自动生成开关。</li>
 * </ol>
 *
 * <p>存储态 open/paused/completed/cancelled ↔ API 态 PENDING/PAUSED/COMPLETED/CANCELLED。
 */
@Service
public class FollowupService {

    private static final Logger log = LoggerFactory.getLogger(FollowupService.class);

    private static final Set<String> KINDS = Set.of("EMAIL", "CALL", "TASK");
    private static final Set<String> OUTCOMES =
            Set.of("EMAIL_SENT", "CALLED", "HANDLED_OUTSIDE", "OTHER");
    private static final Set<String> TERMINAL_LEAD_STATUS =
            Set.of("won", "lost", "do_not_contact");
    private static final Set<String> TERMINAL_EMAIL_STATUS =
            Set.of("UNSUBSCRIBED", "BOUNCED", "INVALID");
    private static final int MAX_RULE_STEPS = 12;
    private static final String DEFAULT_TZ = "Asia/Shanghai";
    static final String AUTO_ACTOR = "System (auto)";

    /** 停止矩阵（EMAIL-FLOW §停止规则；condition/effect/tbd 与 Vue mock 一致）。 */
    private static final List<StopCondition> STOP_MATRIX = List.of(
            new StopCondition("Customer replied or unsubscribed",
                    "Stop all un-finished follow-up tasks for this company", "No"),
            new StopCondition("Email bounced (real DSN)",
                    "Stop all un-finished follow-up tasks for this company", "No"),
            new StopCondition("Lead status won / lost / do_not_contact",
                    "Stop all un-finished follow-up tasks for this company", "No"),
            new StopCondition("Company archived",
                    "Stop all un-finished follow-up tasks for this company", "No"),
            new StopCondition("Contact archived or email disabled",
                    "Stop the follow-up tasks of this contact", "No"),
            new StopCondition("Manual pause or cancel",
                    "Finish this task and record stop_reason", "No"));

    private final FollowupTaskMapper taskMapper;
    private final FollowupRuleMapper ruleMapper;
    private final FollowupTaskHistoryMapper historyMapper;
    private final OwnerSettingMapper ownerSettingMapper;
    private final EmailSuppressionMapper suppressionMapper;
    private final EmailTemplateMapper templateMapper;
    private final ContactMapper contactMapper;
    private final CompanyMapper companyMapper;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public FollowupService(FollowupTaskMapper taskMapper,
                           FollowupRuleMapper ruleMapper,
                           FollowupTaskHistoryMapper historyMapper,
                           OwnerSettingMapper ownerSettingMapper,
                           EmailSuppressionMapper suppressionMapper,
                           EmailTemplateMapper templateMapper,
                           ContactMapper contactMapper,
                           CompanyMapper companyMapper,
                           Clock clock,
                           ObjectMapper objectMapper) {
        this.taskMapper = taskMapper;
        this.ruleMapper = ruleMapper;
        this.historyMapper = historyMapper;
        this.ownerSettingMapper = ownerSettingMapper;
        this.suppressionMapper = suppressionMapper;
        this.templateMapper = templateMapper;
        this.contactMapper = contactMapper;
        this.companyMapper = companyMapper;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    // ================================================================ 查询

    /** 任务列表（view/today/next7/upcoming/open/paused/completed/cancelled/closed/overdue/all）。 */
    public FollowupListResponse page(long ownerId, String view, String keyword, String date,
                                     Long companyId, String grade, String country, Long ruleId,
                                     String kind, String overdue, int page, int size) {
        int p = Math.max(1, page);
        int s = (size < 1 || size > 100) ? 20 : size;
        ZoneId zone = zone(ownerId);
        LocalDate today = LocalDate.now(clock.withZone(zone));
        OffsetDateTime dayStart = atStart(zone, today);
        OffsetDateTime dayEnd = atStart(zone, today.plusDays(1));
        OffsetDateTime next7 = atStart(zone, today.plusDays(7));

        List<String> states = null;
        OffsetDateTime dueFrom = null;
        OffsetDateTime dueTo = null;
        Boolean overdueOnly = null;
        switch (view == null || view.isBlank() ? "all" : view) {
            case "today" -> {
                states = List.of("open", "paused");
                dueFrom = dayStart;
                dueTo = dayEnd;
            }
            case "next7" -> {
                states = List.of("open");
                dueFrom = dayStart;
                dueTo = next7;
            }
            case "upcoming" -> {
                states = List.of("open");
                dueFrom = dayEnd;
            }
            case "open" -> states = List.of("open");
            case "paused" -> states = List.of("paused");
            case "completed" -> states = List.of("completed");
            case "cancelled" -> states = List.of("cancelled");
            case "closed" -> states = List.of("completed", "cancelled");
            case "overdue" -> {
                states = List.of("open", "paused");
                dueFrom = dayStart;
                overdueOnly = Boolean.TRUE;
            }
            default -> {
            }
        }
        if (date != null && !date.isBlank()) {
            LocalDate d = parseDate(date, "date");
            dueFrom = atStart(zone, d);
            dueTo = atStart(zone, d.plusDays(1));
        }
        // Vue 逾期时长桶（OverdueTasksView）：'1-3'|'4-7'|'8-30'|'31+'，按逾期天数分窗。
        OffsetDateTime overdueFrom = null;
        OffsetDateTime overdueTo = null;
        if (overdue != null && !overdue.isBlank()) {
            switch (overdue) {
                case "1-3" -> {
                    overdueFrom = atStart(zone, today.minusDays(3));
                    overdueTo = atStart(zone, today.minusDays(1));
                }
                case "4-7" -> {
                    overdueFrom = atStart(zone, today.minusDays(7));
                    overdueTo = atStart(zone, today.minusDays(4));
                }
                case "8-30" -> {
                    overdueFrom = atStart(zone, today.minusDays(30));
                    overdueTo = atStart(zone, today.minusDays(8));
                }
                case "31+" -> {
                    overdueFrom = atStart(zone, today.minusDays(365));
                    overdueTo = atStart(zone, today.minusDays(31));
                }
                default -> throw malformed("overdue 桶无效：" + overdue + "（1-3/4-7/8-30/31+）");
            }
        }

        List<TaskRow> rows = taskMapper.findPage(ownerId, states, kind, companyId, keyword, grade,
                country, ruleId, dueFrom, dueTo, overdueOnly, overdueFrom, overdueTo,
                (p - 1) * s, s);
        long total = taskMapper.countPage(ownerId, states, kind, companyId, keyword, grade,
                country, ruleId, dueFrom, dueTo, overdueOnly, overdueFrom, overdueTo);

        Map<Long, FollowupRuleMapper.RuleRow> rules = ruleIndex(ownerId);
        Map<Long, SendJobRow> sendJobs = sendJobIndex(rows);
        List<TaskView> records = rows.stream()
                .map(r -> toView(r, rules, sendJobs, dayStart))
                .collect(Collectors.toList());
        Stats stats = stats(ownerId, dayStart, dayEnd, next7);
        return new FollowupListResponse(records, total, p, s, stats);
    }

    /** 详情：行 + 时间线 + 阻断原因 + 规则（平铺 FollowupTaskFull，Vue getTask 契约）。 */
    public FollowupTaskFull detail(long ownerId, long id) {
        TaskRow row = requireRow(ownerId, id);
        Map<Long, FollowupRuleMapper.RuleRow> rules = ruleIndex(ownerId);
        SendJobRow job = taskMapper.findLatestSendJob(ownerId, id);
        Map<Long, SendJobRow> sendJobs = job == null ? Map.of() : Map.of(id, job);
        ZoneId zone = zone(ownerId);
        TaskView task = toView(row, rules, sendJobs, atStart(zone, LocalDate.now(clock.withZone(zone))));
        List<HistoryItem> history = historyMapper.findByTask(ownerId, id, 0, 50).stream()
                .map(this::toHistoryItem)
                .collect(Collectors.toList());
        FollowupRuleMapper.RuleRow rule = row.ruleId() == null ? null : rules.get(row.ruleId());
        List<String> blockers = "paused".equals(row.state()) ? blockers(ownerId, row) : List.of();
        RuleView ruleView = rule == null ? null
                : new RuleView(rule.id(), rule.name(),
                        rule.delayDays() == null ? 0 : rule.delayDays(),
                        rule.kind(), Boolean.TRUE.equals(rule.enabled()));
        return new FollowupTaskFull(task.id(), task.companyId(), task.companyName(),
                task.companyGrade(), task.countryCode(), task.companyArchived(), task.contactId(),
                task.contactName(), task.contactEmail(), task.contactEmailStatus(), task.kind(),
                task.ruleId(), task.ruleName(), task.type(),
                task.dueAt(), task.display(), task.state(), task.stopReason(), task.stoppedAt(),
                task.completedAt(), task.outcome(), task.note(), task.overdueDays(),
                task.relatedEmail(), task.canSend(), history, blockers, ruleView);
    }

    /** 动作后回读：平铺完整视图（create/reschedule/pause/cancel/complete/resume 统一出口）。 */
    private FollowupTaskFull full(long ownerId, long id) {
        return detail(ownerId, id);
    }

    /** 月日历（按 Owner 时区分桶，days 稀疏返回）。 */
    public FollowupCalendar calendar(long ownerId, String month) {
        ZoneId zone = zone(ownerId);
        LocalDate base = LocalDate.now(clock.withZone(zone));
        LocalDate start;
        if (month == null || month.isBlank()) {
            start = base.withDayOfMonth(1);
        } else {
            if (!month.matches("\\d{4}-\\d{2}")) {
                throw malformed("month 无效：" + month + "（需要 YYYY-MM）");
            }
            start = LocalDate.parse(month + "-01").withDayOfMonth(1);
        }
        LocalDate end = start.plusMonths(1);
        List<CalendarRow> rows = taskMapper.calendarRows(ownerId, zone.getId(),
                atStart(zone, start), atStart(zone, end));
        // Vue FollowupCalendar.days 是 Record<string, {open,overdue,completed,paused}>（键控稀疏）。
        Map<String, CalendarDayCell> days = new LinkedHashMap<>();
        for (CalendarRow r : rows) {
            days.put(r.date().toString(),
                    new CalendarDayCell(r.open(), r.overdue(), r.completed(), r.paused()));
        }
        return new FollowupCalendar(start.toString().substring(0, 7), days);
    }

    /** 活动历史（分页 + counts 卡；Vue /followup-history 传 ruleId 过滤）。 */
    public HistoryResponse history(long ownerId, String event, String keyword,
                                   Long ruleId, OffsetDateTime from, OffsetDateTime to,
                                   int page, int size) {
        int p = Math.max(1, page);
        int s = (size < 1 || size > 100) ? 20 : size;
        List<HistoryRow> rows = historyMapper.findPage(ownerId, event, ruleId, keyword, from, to,
                (p - 1) * s, s);
        long total = historyMapper.countPage(ownerId, event, ruleId, keyword, from, to);
        Map<String, Long> c = new HashMap<>();
        for (ActionCount ac : historyMapper.countsByAction(ownerId)) {
            c.put(ac.action(), ac.n());
        }
        long created = c.getOrDefault("created", 0L);
        long completed = c.getOrDefault("completed", 0L);
        long rescheduled = c.getOrDefault("rescheduled", 0L);
        long paused = c.getOrDefault("paused", 0L);
        long resumed = c.getOrDefault("resumed", 0L);
        long cancelled = c.getOrDefault("cancelled", 0L);
        long auto = c.getOrDefault("auto_stopped", 0L);
        EventCounts counts = new EventCounts(created + completed + rescheduled + paused + resumed
                + cancelled + auto, created, completed, rescheduled, paused, resumed, cancelled, auto);
        List<HistoryItem> records = rows.stream().map(this::toHistoryItem)
                .collect(Collectors.toList());
        return new HistoryResponse(records, total, p, s, counts);
    }

    /** 规则页数据（版本化视图 + 停止矩阵 + 模板选项 + 规则变更历史）。 */
    public RulesResponse rules(long ownerId) {
        List<FollowupRuleMapper.RuleRow> rows = ruleMapper.findAll(ownerId);
        List<FollowupRuleView> records = rows.stream().map(this::toRuleView)
                .collect(Collectors.toList());
        long version = rows.stream().mapToLong(r -> r.version() == null ? 0 : r.version())
                .max().orElse(0L);
        OffsetDateTime updatedAt = rows.stream()
                .map(FollowupRuleMapper.RuleRow::updatedAt)
                .filter(Objects::nonNull)
                .max(OffsetDateTime::compareTo)
                .orElse(null);
        // 规则变更历史（V16，meta.history）
        List<RuleHistory> history = ruleMapper.findHistory(ownerId).stream()
                .map(h -> new RuleHistory(h.occurredAt(),
                        h.event() == null ? null
                                : Character.toUpperCase(h.event().charAt(0)) + h.event().substring(1),
                        h.detail()))
                .collect(Collectors.toList());
        return new RulesResponse(records, version, updatedAt, history, STOP_MATRIX,
                templates(ownerId), today(ownerId).toString(), null, null, null);
    }

    // ================================================================ 任务动作

    /** 手动创建任务（dueAt = YYYY-MM-DD，按 Owner 时区当日 10:00 落点）。 */
    @Transactional
    public FollowupTaskFull create(long ownerId, Long actorId, String actorLabel, String requestId,
                                   CreateFollowupRequest request) {
        if (request == null || request.companyId() == null) {
            throw malformed("companyId 必填");
        }
        Company company = companyMapper.findById(ownerId, request.companyId());
        if (company == null) {
            throw BusinessException.notFound("公司不存在: " + request.companyId());
        }
        if ("archived".equals(company.getState())) {
            throw new BusinessException(ErrorKey.COMPANY_ARCHIVED, "公司已归档，不能新建跟进任务");
        }
        String kind = normalizeKind(request.kind());
        LocalDate due = parseDate(request.dueAt(), "dueAt");
        Long contactId = null;
        if (request.contactId() != null) {
            Contact contact = contactMapper.selectById(request.contactId());
            if (contact == null || !Objects.equals(ownerId, contact.getOwnerId())
                    || !Objects.equals(request.companyId(), contact.getCompanyId())) {
                throw malformed("联系人不存在或不属于该公司: " + request.contactId());
            }
            if (contact.getArchivedAt() != null) {
                throw new BusinessException(ErrorKey.CONTACT_ARCHIVED, "联系人已归档，不能新建跟进任务");
            }
            contactId = contact.getId();
        }
        ZoneId zone = zone(ownerId);
        OffsetDateTime dueAt = atTen(zone, due);
        long newId = nextId();
        taskMapper.insertTask(newId, ownerId, request.companyId(), contactId, kind, null, dueAt);
        recordHistory(ownerId, newId, actorId, actorLabel, requestId, "created",
                null, Map.of("state", "open", "kind", kind, "dueAt", dueAt.toString(),
                        "note", request.note() == null ? "" : request.note()));
        log.info("跟进任务创建 owner={} taskId={} companyId={} kind={}",
                ownerId, newId, request.companyId(), kind);
        return full(ownerId, newId);
    }

    /** 改期（open/paused）。 */
    @Transactional
    public FollowupTaskFull reschedule(long ownerId, Long actorId, String actorLabel, String requestId,
                               long id, RescheduleRequest request) {
        TaskRow row = requireRow(ownerId, id);
        requireOpenOrPaused(row, "改期");
        if (request == null || request.dueAt() == null) {
            throw malformed("dueAt 必填（YYYY-MM-DD）");
        }
        LocalDate due = parseDate(request.dueAt(), "dueAt");
        ZoneId zone = zone(ownerId);
        OffsetDateTime at = atTen(zone, due);
        if (taskMapper.reschedule(ownerId, id, at) == 0) {
            throw conflict("改期失败：任务状态已变化");
        }
        recordHistory(ownerId, id, actorId, actorLabel, requestId, "rescheduled",
                Map.of("dueAt", String.valueOf(row.dueAt())),
                Map.of("dueAt", at.toString(),
                        "reason", request.reason() == null ? "" : request.reason()));
        return full(ownerId, id);
    }

    /**
     * 完成（F7）：仅在已定义条件满足时。
     *
     * <p>条件：EMAIL_SENT 需同任务存在 ACCEPTED 发信作业；HANDLED_OUTSIDE/OTHER 需 ≥3 字备注。
     * 幂等：已完成任务再次提交 → 回原视图 + 已存在的下一步，不新增行；下一任务由
     * {@code uk_followup_open_rule} 部分唯一索引兜底并发。
     */
    @Transactional
    public CompleteResult complete(long ownerId, Long actorId, String actorLabel, String requestId,
                                   long id, CompleteRequest request) {
        TaskRow row = requireRow(ownerId, id);
        if ("cancelled".equals(row.state())) {
            throw conflict("任务已取消，不能完成");
        }
        if ("completed".equals(row.state())) {
            log.info("跟进任务重复完成（幂等重放，不生成新任务）taskId={} owner={}", id, ownerId);
            return new CompleteResult(full(ownerId, id), findNextForTask(ownerId, row));
        }
        String outcome = normalizeOutcome(request == null ? null : request.outcome());
        String note = request == null || request.note() == null ? null : request.note().trim();
        if ("EMAIL_SENT".equals(outcome)) {
            SendJobRow job = taskMapper.findLatestSendJob(ownerId, id);
            if (job == null || !"ACCEPTED".equals(job.status())) {
                throw validation("EMAIL_SENT 需要先经发信作业真实发出（关联发信状态=ACCEPTED）");
            }
            note = note == null || note.isEmpty()
                    ? "邮件已发出（job " + job.id() + " ACCEPTED）" : note;
        }
        if (("HANDLED_OUTSIDE".equals(outcome) || "OTHER".equals(outcome))
                && (note == null || note.length() < 3)) {
            throw validation(outcome + " 需填写至少 3 字符的备注");
        }
        if (taskMapper.complete(ownerId, id, outcome, note, OffsetDateTime.now(clock)) == 0) {
            // 并发重复完成：另一事务已完成，走幂等分支
            log.info("跟进任务并发完成（幂等）taskId={} owner={}", id, ownerId);
            return new CompleteResult(full(ownerId, id), findNextForTask(ownerId, row));
        }
        recordHistory(ownerId, id, actorId, actorLabel, requestId, "completed",
                Map.of("state", row.state()),
                Map.of("state", "completed", "outcome", outcome,
                        "note", note == null ? "" : note));
        NextView next = null;
        boolean schedule = request == null || request.scheduleNext() == null
                || request.scheduleNext();
        if (row.ruleId() != null && schedule) {
            next = createNextTask(ownerId, row);
        }
        return new CompleteResult(full(ownerId, id), next);
    }

    /** 暂停（open → paused）。 */
    @Transactional
    public FollowupTaskFull pause(long ownerId, Long actorId, String actorLabel, String requestId,
                          long id, PauseRequest request) {
        TaskRow row = requireRow(ownerId, id);
        if (!"open".equals(row.state())) {
            throw conflict("只有未开始（PENDING）的任务可以暂停");
        }
        String reason = request == null ? null : request.reason();
        if (reason == null || reason.trim().length() < 3) {
            throw validation("暂停原因至少 3 字符");
        }
        if (taskMapper.pause(ownerId, id, reason.trim()) == 0) {
            throw conflict("暂停失败：任务状态已变化");
        }
        recordHistory(ownerId, id, actorId, actorLabel, requestId, "paused",
                Map.of("state", "open"), Map.of("state", "paused", "reason", reason.trim()));
        return full(ownerId, id);
    }

    /**
     * 恢复（F4）：先复检停止矩阵——条件仍生效则 409 并回传 blockers；
     * 逾期任务恢复后挪到今天 10:00（movedToToday=true，与 Docker 前端提示一致）。
     */
    @Transactional
    public ResumeResult resume(long ownerId, Long actorId, String actorLabel, String requestId,
                               long id) {
        TaskRow row = requireRow(ownerId, id);
        if (!"paused".equals(row.state())) {
            throw conflict("只有已暂停（PAUSED）的任务可以恢复");
        }
        List<String> blockers = blockers(ownerId, row);
        if (!blockers.isEmpty()) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "恢复被阻断（停止矩阵条件仍在生效）: " + String.join("；", blockers),
                    com.pcb.leadintelligence.platform.web.ErrorDetails.of(
                            ErrorKey.STATE_CONFLICT.name(), Map.of("blockers", blockers)));
        }
        ZoneId zone = zone(ownerId);
        LocalDate today = LocalDate.now(clock.withZone(zone));
        OffsetDateTime todayStart = atStart(zone, today);
        boolean overdue = row.dueAt() != null && row.dueAt().isBefore(todayStart);
        OffsetDateTime moveToToday = overdue ? atTen(zone, today) : null;
        if (taskMapper.resume(ownerId, id, moveToToday) == 0) {
            throw conflict("恢复失败：任务状态已变化");
        }
        recordHistory(ownerId, id, actorId, actorLabel, requestId, "resumed",
                Map.of("state", "paused"),
                Map.of("state", "open", "movedToToday", String.valueOf(overdue)));
        return new ResumeResult(full(ownerId, id), overdue);
    }

    /** 取消（open → cancelled）。 */
    @Transactional
    public FollowupTaskFull cancel(long ownerId, Long actorId, String actorLabel, String requestId,
                          long id, CancelRequest request) {
        TaskRow row = requireRow(ownerId, id);
        if (!"open".equals(row.state())) {
            throw conflict("只有未开始（PENDING）的任务可以取消");
        }
        String reason = request == null ? null : request.reason();
        if (reason == null || reason.trim().length() < 3) {
            throw validation("取消原因至少 3 字符");
        }
        if (taskMapper.cancel(ownerId, id, reason.trim(), OffsetDateTime.now(clock)) == 0) {
            throw conflict("取消失败：任务状态已变化");
        }
        recordHistory(ownerId, id, actorId, actorLabel, requestId, "cancelled",
                Map.of("state", "open"), Map.of("state", "cancelled", "reason", reason.trim()));
        return full(ownerId, id);
    }

    /** 批量（reschedule / pause）：逐条执行，单项失败不阻断其余。 */
    @Transactional
    public BulkResult bulk(long ownerId, Long actorId, String actorLabel, String requestId,
                           BulkRequest request) {
        if (request == null || request.ids() == null || request.ids().isEmpty()) {
            throw malformed("ids 不能为空");
        }
        String action = request.action() == null ? "" : request.action().trim().toLowerCase(Locale.ROOT);
        if (!"reschedule".equals(action) && !"pause".equals(action)) {
            throw malformed("action 仅支持 reschedule / pause");
        }
        String dueAt = request.dueAt();
        if ("reschedule".equals(action) && (dueAt == null || dueAt.isBlank())) {
            dueAt = today(ownerId).plusDays(1).toString();
        }
        int done = 0;
        List<BulkFailure> failed = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(request.ids())) {
            if (id == null) {
                continue;
            }
            try {
                if ("reschedule".equals(action)) {
                    reschedule(ownerId, actorId, actorLabel, requestId, id,
                            new RescheduleRequest(dueAt, request.reason()));
                } else {
                    pause(ownerId, actorId, actorLabel, requestId, id,
                            new PauseRequest(request.reason()));
                }
                done++;
            } catch (BusinessException ex) {
                failed.add(new BulkFailure(id, ex.errorKey().code(), ex.getMessage()));
            }
        }
        return new BulkResult(done, failed);
    }

    // ================================================================ 规则

    /** 批量新增规则步骤（≤12、delayDays 唯一 0..365、EMAIL 步需启用模板）。 */
    @Transactional
    public RulesResponse createRules(long ownerId, Long actorId, String actorLabel,
                                     String requestId, RuleCreateRequest request) {
        if (request == null || request.steps() == null || request.steps().isEmpty()) {
            throw malformed("steps 不能为空");
        }
        if (request.steps().size() > MAX_RULE_STEPS) {
            throw validation("规则步骤不能超过 " + MAX_RULE_STEPS + " 步");
        }
        List<FollowupRuleMapper.RuleRow> existing = ruleMapper.findAll(ownerId);
        Set<Integer> usedDelays = existing.stream()
                .map(FollowupRuleMapper.RuleRow::delayDays)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        int order = existing.stream()
                .mapToInt(r -> r.orderNo() == null ? 0 : r.orderNo())
                .max().orElse(0);
        Map<Long, EmailTemplate> templates = templateIndex(ownerId);
        for (RuleStepRequest step : request.steps()) {
            if (step == null || step.name() == null || step.name().trim().isBlank()) {
                throw validation("步骤名称不能为空");
            }
            if (step.delayDays() < 0 || step.delayDays() > 365) {
                throw validation("delayDays 必须在 0..365：" + step.delayDays());
            }
            if (!usedDelays.add(step.delayDays())) {
                throw conflict("delayDays 必须唯一：" + step.delayDays());
            }
            String kind = normalizeKind(step.kind());
            if ("EMAIL".equals(kind) && !templateEnabled(templates, step.templateId())) {
                throw validation("EMAIL 步骤必须绑定启用状态的模板");
            }
        }
        List<Long> createdRuleIds = new ArrayList<>();
        for (RuleStepRequest step : request.steps()) {
            String kind = normalizeKind(step.kind());
            FollowupRule rule = new FollowupRule();
            rule.setOwnerId(ownerId);
            rule.setName(step.name().trim());
            rule.setOrderNo(++order);
            rule.setDelayDays(step.delayDays());
            rule.setKind(kind);
            rule.setTemplateId("EMAIL".equals(kind) ? step.templateId() : null);
            rule.setEnabled(step.enabled() == null || step.enabled());
            rule.setVersion(1);
            rule.setCreatedAt(OffsetDateTime.now(clock));
            rule.setUpdatedAt(OffsetDateTime.now(clock));
            ruleMapper.insert(rule);
            createdRuleIds.add(rule.getId());
        }
        for (Long ruleId : createdRuleIds) {
            recordRuleHistory(ownerId, ruleId, "created", "新增跟进规则步骤", 1);
        }
        log.info("跟进规则新增 owner={} steps={} actor={}", ownerId, request.steps().size(), actorLabel);
        return rules(ownerId);
    }

    /** 更新规则（乐观锁；day-0 步骤不可编辑）。返回 RulesResponse（Vue updateRule 契约）。 */
    @Transactional
    public RulesResponse updateRule(long ownerId, Long actorId, String actorLabel,
                                       String requestId, long id, UpdateRuleRequest request) {
        FollowupRule rule = ruleMapper.findById(ownerId, id);
        if (rule == null) {
            throw BusinessException.notFound("规则不存在: " + id);
        }
        int delayDays = rule.getDelayDays() == null ? 0 : rule.getDelayDays();
        if (delayDays == 0) {
            throw conflict("Day 0 步骤不可编辑（首日触达锚点）");
        }
        int currentVersion = rule.getVersion() == null ? 0 : rule.getVersion();
        if (request == null) {
            throw malformed("请求体不能为空");
        }
        if (request.version() != currentVersion) {
            throw staleVersion(currentVersion);
        }
        String name = (request.name() == null || request.name().isBlank())
                ? rule.getName() : request.name().trim();
        String kind = request.kind() == null ? rule.getKind() : normalizeKind(request.kind());
        int newDelay = request.delayDays() == null ? delayDays : request.delayDays();
        Long templateId = request.templateId() == null ? rule.getTemplateId() : request.templateId();
        boolean enabled = request.enabled() == null
                ? Boolean.TRUE.equals(rule.getEnabled()) : request.enabled();
        if (newDelay < 0 || newDelay > 365) {
            throw validation("delayDays 必须在 0..365");
        }
        if ("EMAIL".equals(kind) && !templateEnabled(templateIndex(ownerId), templateId)) {
            throw validation("EMAIL 步骤必须绑定启用状态的模板");
        }
        if (ruleMapper.updateWithVersion(ownerId, id, currentVersion, name, newDelay, kind,
                templateId, enabled) == 0) {
            throw staleVersion(currentVersion);
        }
        recordRuleHistory(ownerId, id, "updated",
                "更新步骤「" + name + "」delayDays=" + newDelay + " kind=" + kind,
                currentVersion + 1);
        log.info("跟进规则更新 owner={} ruleId={} actor={}", ownerId, id, actorLabel);
        return rules(ownerId);
    }

    /**
     * 删除规则：无未终结任务时真删除；有未终结任务时降级为禁用并保留任务
     * （Vue deleteRule 契约：{disabled:true, deleted:false, openTasksKept}）。
     */
    @Transactional
    public RulesResponse deleteRule(long ownerId, long id) {
        FollowupRule rule = ruleMapper.findById(ownerId, id);
        if (rule == null) {
            throw BusinessException.notFound("规则不存在: " + id);
        }
        long openTasks = taskMapper.countOpenByRule(ownerId, id);
        if (openTasks > 0) {
            if (ruleMapper.disable(ownerId, id) == 0) {
                throw conflict("禁用失败：规则状态已变化");
            }
            recordRuleHistory(ownerId, id, "disabled",
                    "存在 " + openTasks + " 个未终结任务，删除降级为禁用",
                    rule.getVersion() == null ? 1 : rule.getVersion() + 1);
            log.info("跟进规则删除降级为禁用 owner={} ruleId={} openTasks={}", ownerId, id, openTasks);
            return new RulesResponse(List.of(), 0L, null, List.of(), STOP_MATRIX,
                    templates(ownerId), today(ownerId).toString(), openTasks, true, false);
        }
        if (ruleMapper.deleteIfNoOpenTasks(ownerId, id) == 0) {
            throw conflict("删除失败：存在未终结任务");
        }
        recordRuleHistory(ownerId, id, "deleted", "规则删除",
                rule.getVersion() == null ? 1 : rule.getVersion());
        log.info("跟进规则删除 owner={} ruleId={}", ownerId, id);
        return new RulesResponse(List.of(), 0L, null, List.of(), STOP_MATRIX,
                templates(ownerId), today(ownerId).toString(), 0L, false, true);
    }

    // ================================================================ 停止矩阵 / 自动生成

    /**
     * 公司维度停止矩阵（公司归档 / won / lost / do_not_contact）。
     *
     * @param trigger 触发来源（归档、状态变更、手动），只用于日志
     * @return 被停止的任务数
     */
    @Transactional
    public int applyStopMatrixByCompany(long ownerId, long companyId, String trigger) {
        Company company = companyMapper.findById(ownerId, companyId);
        if (company == null) {
            return 0;
        }
        String reason = null;
        if ("archived".equals(company.getState())) {
            reason = "COMPANY_ARCHIVED";
        } else if (company.getLeadStatus() != null
                && TERMINAL_LEAD_STATUS.contains(company.getLeadStatus().toLowerCase(Locale.ROOT))) {
            reason = "STOP_STATUS";
        }
        if (reason == null) {
            return 0;
        }
        return applyStop(ownerId, companyId, reason, trigger);
    }

    /** 联系人维度停止矩阵（抑制 / 邮箱失效 / 无邮箱）。 */
    @Transactional
    public int applyStopMatrixByContact(long ownerId, long contactId, String trigger) {
        List<TaskRow> rows = taskMapper.findOpenByContact(ownerId, contactId);
        int stopped = 0;
        for (TaskRow row : rows) {
            String reason = stopReasonFor(ownerId, row);
            if (reason != null || row.contactId() == null) {
                stopOne(ownerId, row, reason == null ? "NO_CONTACT_EMAIL" : reason, trigger);
                stopped++;
            }
        }
        return stopped;
    }

    /**
     * 抑制名单变更钩子：抑制新增（回复退订/退信/失效）→ 停止相关任务；
     * 抑制移除 → 不回滚已停止的任务（需人工恢复），仅留日志。
     */
    @Transactional
    public int onSuppressionCreated(long ownerId, String email, String reason) {
        if (email == null || email.isBlank()) {
            return 0;
        }
        Contact contact = contactMapper.findByOwnerAndEmail(ownerId, email);
        if (contact == null) {
            return 0;
        }
        return applyStopMatrixByContact(ownerId, contact.getId(), "suppression:" + reason);
    }

    /**
     * 发信被接受钩子（幂等）：完成关联跟进任务（EMAIL_SENT）并生成下一步。
     *
     * @param jobId 发信作业 id（用于原子性关联判定）
     */
    @Transactional
    public void onSendAccepted(long ownerId, long jobId, Long followupTaskId,
                               String actorLabel) {
        if (followupTaskId == null) {
            return;
        }
        TaskRow row = taskMapper.findRowById(ownerId, followupTaskId);
        if (row == null) {
            return;
        }
        if (!"open".equals(row.state()) && !"paused".equals(row.state())) {
            return;
        }
        CompleteRequest req = new CompleteRequest("EMAIL_SENT",
                "邮件已发出（job " + jobId + " ACCEPTED）", true);
        complete(ownerId, null, actorLabel == null ? AUTO_ACTOR : actorLabel,
                "job:" + jobId, followupTaskId, req);
    }

    /**
     * 自动生成开关：公司首次出站时按规则创建首个后续任务（幂等）。
     *
     * <p>开关取 {@code owner_settings.followup.autoCreateTasks}（默认 true）；
     * 已有 open/paused 任务时不重复创建。
     */
    @Transactional
    public int ensurePlanStarted(long ownerId, long companyId, Long contactId) {
        if (!autoCreateEnabled(ownerId)) {
            return 0;
        }
        if (taskMapper.countOpenByCompany(ownerId, companyId) > 0) {
            return 0;
        }
        List<FollowupRuleMapper.RuleRow> rules = ruleMapper.findAll(ownerId).stream()
                .filter(r -> Boolean.TRUE.equals(r.enabled()))
                .filter(r -> r.delayDays() != null)
                .collect(Collectors.toList());
        if (rules.isEmpty()) {
            return 0;
        }
        ZoneId zone = zone(ownerId);
        // 数据模型：followup_rules 一行即一个步骤（order_no 排序）。
        // 启动计划只创建第一步（delay_days 最小）；后续步骤在完成上一步时由
        // createNextTask 生成，避免一次性铺开整条链。
        FollowupRuleMapper.RuleRow first = rules.stream()
                .min(Comparator.comparingInt(r -> r.delayDays() == null ? Integer.MAX_VALUE : r.delayDays()))
                .orElse(null);
        if (first == null) {
            return 0;
        }
        LocalDate due = today(ownerId).plusDays(first.delayDays());
        long newId = nextId();
        try {
            taskMapper.insertTask(newId, ownerId, companyId, contactId, first.kind(), first.id(),
                    atTen(zone, due));
            recordHistory(ownerId, newId, null, AUTO_ACTOR, "auto-plan", "created",
                    Map.of(), Map.of("state", "open", "ruleId", String.valueOf(first.id()),
                            "dueAt", atTen(zone, due).toString()));
            log.info("跟进计划自动生成 owner={} company={} rule={}（首步）", ownerId, companyId, first.id());
            return 1;
        } catch (DuplicateKeyException ex) {
            // uk_followup_open_rule 命中：并发下已有同规则未终结任务，跳过
            log.debug("自动生成命中唯一索引，跳过 owner={} company={} rule={}",
                    ownerId, companyId, first.id());
            return 0;
        }
    }

    // ================================================================ 内部：查询辅助

    private Stats stats(long ownerId, OffsetDateTime dayStart, OffsetDateTime dayEnd,
                        OffsetDateTime next7) {
        StatsRow r = taskMapper.stats(ownerId, dayStart, dayEnd, next7,
                dayStart.minusDays(6), dayEnd, dayStart);
        return new Stats(r.dueToday(), r.overdue(), r.next7(), r.completed7(),
                r.completedToday(), r.paused(), r.open());
    }

    private TaskRow requireRow(long ownerId, long id) {
        TaskRow row = taskMapper.findRowById(ownerId, id);
        if (row == null) {
            throw BusinessException.notFound("跟进任务不存在: " + id);
        }
        return row;
    }

    private static void requireOpenOrPaused(TaskRow row, String action) {
        if (!"open".equals(row.state()) && !"paused".equals(row.state())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "任务已终结，不能" + action);
        }
    }


    private Map<Long, FollowupRuleMapper.RuleRow> ruleIndex(long ownerId) {
        Map<Long, FollowupRuleMapper.RuleRow> map = new LinkedHashMap<>();
        for (FollowupRuleMapper.RuleRow row : ruleMapper.findAll(ownerId)) {
            map.put(row.id(), row);
        }
        return map;
    }

    private Map<Long, SendJobRow> sendJobIndex(List<TaskRow> rows) {
        Map<Long, SendJobRow> map = new HashMap<>();
        for (TaskRow row : rows) {
            if (!"EMAIL".equals(row.kind())) {
                continue;
            }
            SendJobRow job = taskMapper.findLatestSendJob(row.ownerId(), row.id());
            if (job != null) {
                map.put(row.id(), job);
            }
        }
        return map;
    }

    private Map<Long, EmailTemplate> templateIndex(long ownerId) {
        Map<Long, EmailTemplate> map = new HashMap<>();
        for (EmailTemplate tpl : templateMapper.findPage(ownerId, null, 200, 0)) {
            map.put(tpl.getId(), tpl);
        }
        return map;
    }

    private List<TemplateOption> templates(long ownerId) {
        return templateMapper.findPage(ownerId, null, 200, 0).stream()
                .map(t -> new TemplateOption(t.getId(), t.getTemplateName(), t.getCategory(),
                        t.getVersion() == null ? 1 : t.getVersion()))
                .collect(Collectors.toList());
    }

    private static boolean templateEnabled(Map<Long, EmailTemplate> templates, Long templateId) {
        if (templateId == null) {
            return false;
        }
        EmailTemplate tpl = templates.get(templateId);
        return tpl != null && Boolean.TRUE.equals(tpl.getEnabled());
    }

    private TaskView toView(TaskRow row, Map<Long, FollowupRuleMapper.RuleRow> rules,
                            Map<Long, SendJobRow> sendJobs, OffsetDateTime dayStart) {
        String state = apiState(row.state());
        String display = displayOf(row.state(), row.dueAt(), dayStart);
        FollowupRuleMapper.RuleRow rule = row.ruleId() == null ? null : rules.get(row.ruleId());
        String label;
        if (rule == null) {
            label = "手动任务";
        } else {
            int delay = rule.delayDays() == null ? 0 : rule.delayDays();
            label = delay == 0 ? "Day 0 · " + rule.name() : "Day " + delay + " · " + rule.name();
        }
        SendJobRow job = sendJobs.get(row.id());
        return new TaskView(row.id(), row.companyId(), row.companyName(), row.leadGrade(),
                row.countryCode(), "archived".equals(row.companyState()), row.contactId(),
                row.contactName(), row.email(), row.emailStatus(), row.kind(), row.ruleId(),
                rule == null ? null : rule.name(), label,
                row.dueAt() == null ? 0L : row.dueAt().toInstant().toEpochMilli(),
                display, state, row.stopReason(), row.stoppedAt(), row.completedAt(),
                row.outcome(), row.note(), overdueDays(row.dueAt(), dayStart),
                job == null ? null
                        : new com.pcb.leadintelligence.followup.dto.FollowupDtos.RelatedEmail(
                                job.id(), job.subject(), job.createdAt(), job.status()),
                canSend(row));
    }

    /** canSend = EMAIL 任务 + 有邮箱 + 公司未归档 + 公司状态可联系 + 邮箱未被抑制（Vue 门控同源）。 */
    private boolean canSend(TaskRow row) {
        if (!"EMAIL".equals(row.kind())) {
            return false;
        }
        if ("archived".equals(row.companyState())) {
            return false;
        }
        if (row.email() == null || row.email().isBlank()) {
            return false;
        }
        if (row.emailStatus() != null
                && TERMINAL_EMAIL_STATUS.contains(row.emailStatus().toUpperCase(Locale.ROOT))) {
            return false;
        }
        return suppressionMapper.countForEmail(row.ownerId(), row.email()) == 0;
    }

    private static String apiState(String stored) {
        return switch (stored == null ? "" : stored) {
            case "open" -> "PENDING";
            case "paused" -> "PAUSED";
            case "completed" -> "COMPLETED";
            case "cancelled" -> "CANCELLED";
            default -> "PENDING";
        };
    }

    private static String displayOf(String stored, OffsetDateTime dueAt, OffsetDateTime dayStart) {
        if ("completed".equals(stored)) {
            return "COMPLETED";
        }
        if ("cancelled".equals(stored)) {
            return "CANCELLED";
        }
        if ("paused".equals(stored)) {
            return "PAUSED";
        }
        if (dueAt == null) {
            return "UPCOMING";
        }
        if (dueAt.isBefore(dayStart)) {
            return "OVERDUE";
        }
        return dueAt.isBefore(dayStart.plusDays(1)) ? "DUE" : "UPCOMING";
    }

    private static int overdueDays(OffsetDateTime dueAt, OffsetDateTime dayStart) {
        if (dueAt == null || !dueAt.isBefore(dayStart)) {
            return 0;
        }
        return (int) ChronoUnit.DAYS.between(dueAt.toLocalDate(), dayStart.toLocalDate());
    }

    private FollowupRuleView toRuleView(FollowupRuleMapper.RuleRow row) {
        return new FollowupRuleView(row.id(), row.name(),
                row.orderNo() == null ? 0 : row.orderNo(),
                row.delayDays() == null ? 0 : row.delayDays(),
                row.kind(), row.templateId(), row.templateName(),
                Boolean.TRUE.equals(row.templateEnabled()),
                row.templateVersion() == null ? 0 : row.templateVersion(),
                Boolean.TRUE.equals(row.enabled()),
                row.version() == null ? 0 : row.version(),
                row.openTasks(), row.completedTasks(), row.createdAt(), row.updatedAt());
    }

    private HistoryItem toHistoryItem(HistoryRow row) {
        // Vue FollowupHistoryItem.event 首字母大写（Created/Completed/...）。
        String action = row.action();
        String event = action == null || action.isEmpty() ? action
                : Character.toUpperCase(action.charAt(0)) + action.substring(1);
        return new HistoryItem(row.occurredAt(), row.companyId(), row.companyName(),
                row.contactName(), row.taskId(), typeOf(row), event,
                detailOf(row), row.actorLabel());
    }

    private static String typeOf(HistoryRow row) {
        Object after = row.afterData();
        if (after instanceof Map<?, ?> map && map.get("kind") != null) {
            return String.valueOf(map.get("kind"));
        }
        return "TASK";
    }

    private String detailOf(HistoryRow row) {
        if (row.afterData() == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(row.afterData());
        } catch (Exception ex) {
            return String.valueOf(row.afterData());
        }
    }

    private void recordHistory(long ownerId, long taskId, Long actorId, String actorLabel,
                               String requestId, String action, Map<String, Object> before,
                               Map<String, Object> after) {
        String beforeJson = toJson(before == null ? Map.of() : before);
        String afterJson = toJson(after == null ? Map.of() : after);
        historyMapper.insert(nextId(), ownerId, taskId, action, actorId,
                actorLabel == null || actorLabel.isBlank() ? "Owner" : actorLabel,
                requestId, beforeJson, afterJson, OffsetDateTime.now(clock));
    }

    /** 雪花风格 ID（同 EmailSendService.nextId()：UUID 高位掩符号，碰撞概率极低）。 */
    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }

    /** 规则变更留痕（V16）。 */
    private void recordRuleHistory(long ownerId, long ruleId, String event, String detail,
                                   int version) {
        try {
            ruleMapper.insertHistory(nextId(), ownerId, ruleId, event, detail, version,
                    OffsetDateTime.now(clock));
        } catch (Exception ex) {
            log.warn("规则历史留痕失败（不影响主操作）ruleId={} event={}", ruleId, event, ex);
        }
    }

    private String toJson(Map<String, Object> value) {
        try {
            JsonNode node = objectMapper.valueToTree(value);
            return objectMapper.writeValueAsString(node);
        } catch (Exception ex) {
            throw new BusinessException(ErrorKey.INTERNAL_ERROR, "审计数据序列化失败", null, ex);
        }
    }

    // ================================================================ 内部：下一步 / 停止

    /**
     * 生成下一步（F7 幂等核心）：找同规则序列中 delayDays 更大的下一个启用步骤，
     * 若该步骤已有未终结任务则直接返回它（重复操作只生成一个）。
     */
    private NextView createNextTask(long ownerId, TaskRow current) {
        Map<Long, FollowupRuleMapper.RuleRow> rules = ruleIndex(ownerId);
        FollowupRuleMapper.RuleRow currentRule = rules.get(current.ruleId());
        if (currentRule == null || currentRule.delayDays() == null) {
            return null;
        }
        // 自动跟进下一步只由 EMAIL 规则生成（与 Vue nextRuleOf 口径一致；CALL/TASK 是独立动作）
        FollowupRuleMapper.RuleRow nextRule = rules.values().stream()
                .filter(r -> Boolean.TRUE.equals(r.enabled()))
                .filter(r -> "EMAIL".equals(r.kind()))
                .filter(r -> r.delayDays() != null && r.delayDays() > currentRule.delayDays())
                .min((a, b) -> Integer.compare(a.delayDays(), b.delayDays()))
                .orElse(null);
        if (nextRule == null) {
            return null;
        }
        // 幂等：该规则该公司下已有 open/paused 任务 → 直接复用（部分唯一索引也会拒绝重复插入）
        TaskRow existing = taskMapper.findOpenByRule(ownerId, nextRule.id(), current.companyId())
                .stream().findFirst().orElse(null);
        if (existing != null) {
            return new NextView(existing.id(), nextRule.id(), nextRule.name(),
                    existing.dueAt() == null ? 0L : existing.dueAt().toInstant().toEpochMilli());
        }
        ZoneId zone = zone(ownerId);
        OffsetDateTime dueAt = atTen(zone, today(ownerId).plusDays(nextRule.delayDays()));
        Long contactId = current.contactId() != null ? current.contactId()
                : primaryContact(ownerId, current.companyId());
        long newId = nextId();
        try {
            taskMapper.insertTask(newId, ownerId, current.companyId(), contactId, nextRule.kind(),
                    nextRule.id(), dueAt);
        } catch (DuplicateKeyException ex) {
            log.info("下一步生成命中唯一索引（并发幂等）owner={} company={} rule={}",
                    ownerId, current.companyId(), nextRule.id());
            TaskRow raced = taskMapper.findOpenByRule(ownerId, nextRule.id(), current.companyId())
                    .stream().findFirst().orElse(null);
            return raced == null ? null
                    : new NextView(raced.id(), nextRule.id(), nextRule.name(),
                            raced.dueAt() == null ? 0L : raced.dueAt().toInstant().toEpochMilli());
        }
        recordHistory(ownerId, newId, null, AUTO_ACTOR, "auto-next", "created",
                Map.of(), Map.of("state", "open", "ruleId", String.valueOf(nextRule.id()),
                        "dueAt", dueAt.toString(), "fromTask", String.valueOf(current.id())));
        log.info("下一步任务生成 owner={} from={} next={} rule={} due={}",
                ownerId, current.id(), newId, nextRule.id(), dueAt);
        return new NextView(newId, nextRule.id(), nextRule.name(),
                dueAt.toInstant().toEpochMilli());
    }

    /** 幂等分支用：取本任务已生成的下一步（同公司 + 更晚 EMAIL 规则 + 未终结）。 */
    private NextView findNextForTask(long ownerId, TaskRow current) {
        if (current.ruleId() == null) {
            return null;
        }
        Map<Long, FollowupRuleMapper.RuleRow> rules = ruleIndex(ownerId);
        FollowupRuleMapper.RuleRow currentRule = rules.get(current.ruleId());
        if (currentRule == null || currentRule.delayDays() == null) {
            return null;
        }
        FollowupRuleMapper.RuleRow nextRule = rules.values().stream()
                .filter(r -> Boolean.TRUE.equals(r.enabled()))
                .filter(r -> "EMAIL".equals(r.kind()))
                .filter(r -> r.delayDays() != null && r.delayDays() > currentRule.delayDays())
                .min((a, b) -> Integer.compare(a.delayDays(), b.delayDays()))
                .orElse(null);
        if (nextRule == null) {
            return null;
        }
        TaskRow next = taskMapper.findOpenByRule(ownerId, nextRule.id(), current.companyId())
                .stream().findFirst().orElse(null);
        return next == null ? null
                : new NextView(next.id(), nextRule.id(), nextRule.name(),
                        next.dueAt() == null ? 0L : next.dueAt().toInstant().toEpochMilli());
    }

    private Long primaryContact(long ownerId, long companyId) {
        for (Contact c : contactMapper.findByCompany(ownerId, companyId)) {
            if (c.getArchivedAt() == null && c.getEmail() != null && !c.getEmail().isBlank()) {
                return c.getId();
            }
        }
        return null;
    }

    private int applyStop(long ownerId, long companyId, String reason, String trigger) {
        List<TaskRow> rows = taskMapper.findOpenByCompany(ownerId, companyId);
        int stopped = 0;
        for (TaskRow row : rows) {
            stopOne(ownerId, row, reason, trigger);
            stopped++;
        }
        if (stopped > 0) {
            log.info("停止矩阵命中 owner={} company={} reason={} trigger={} stopped={}",
                    ownerId, companyId, reason, trigger, stopped);
        }
        return stopped;
    }

    private void stopOne(long ownerId, TaskRow row, String reason, String trigger) {
        if (taskMapper.cancel(ownerId, row.id(), reason, OffsetDateTime.now(clock)) == 0) {
            return;
        }
        recordHistory(ownerId, row.id(), null, AUTO_ACTOR, "stop:" + trigger, "auto_stopped",
                Map.of("state", row.state()), Map.of("state", "cancelled", "reason", reason));
        log.info("跟进任务自动停止 owner={} task={} reason={} trigger={}",
                ownerId, row.id(), reason, trigger);
    }

    /** 阻断原因（恢复复检 / 详情 blockers 同源）。 */
    private List<String> blockers(long ownerId, TaskRow row) {
        List<String> list = new ArrayList<>();
        Company company = companyMapper.findById(ownerId, row.companyId());
        if (company == null) {
            list.add("COMPANY_NOT_FOUND");
            return list;
        }
        if ("archived".equals(company.getState())) {
            list.add("COMPANY_ARCHIVED");
        }
        String leadStatus = company.getLeadStatus() == null ? null
                : company.getLeadStatus().toLowerCase(Locale.ROOT);
        if (leadStatus != null && TERMINAL_LEAD_STATUS.contains(leadStatus)) {
            list.add("STOP_STATUS");
        }
        String reason = stopReasonFor(ownerId, row);
        if (reason != null) {
            list.add(reason);
        } else if (row.contactId() == null && "EMAIL".equals(row.kind())) {
            list.add("NO_CONTACT_EMAIL");
        }
        return list;
    }

    /** 联系人维度的停止原因（null = 无阻断）。 */
    private String stopReasonFor(long ownerId, TaskRow row) {
        if (row.contactId() == null) {
            return "EMAIL".equals(row.kind()) ? "NO_CONTACT_EMAIL" : null;
        }
        Contact contact = contactMapper.selectById(row.contactId());
        if (contact == null || !Objects.equals(ownerId, contact.getOwnerId())) {
            return "NO_CONTACT_EMAIL";
        }
        String email = contact.getEmail();
        if (email == null || email.isBlank()) {
            return "NO_CONTACT_EMAIL";
        }
        if (contact.getEmailStatus() != null
                && TERMINAL_EMAIL_STATUS.contains(contact.getEmailStatus().toUpperCase(Locale.ROOT))) {
            return "BAD_EMAIL_STATUS";
        }
        if (suppressionMapper.countForEmail(ownerId, email) > 0) {
            List<String> reasons = suppressionMapper.findReasons(ownerId, email);
            boolean unsubscribed = reasons.stream()
                    .anyMatch(r -> "UNSUBSCRIBED".equalsIgnoreCase(r));
            // 退订与退信/失效分开标注（Vue blockers 文案按 reason 区分）
            return unsubscribed ? "UNSUBSCRIBED" : "EMAIL_SUPPRESSED";
        }
        return null;
    }

    // ================================================================ 内部：时区 / 设置

    /** Owner 时区（owner_settings.followup.workingHours.timezone，缺省 Asia/Shanghai）。 */
    ZoneId zone(long ownerId) {
        OwnerSetting setting = ownerSettingMapper.findByOwner(ownerId);
        String tz = null;
        if (setting != null && setting.getFollowup() != null) {
            JsonNode node = setting.getFollowup();
            JsonNode wh = node.path("workingHours").path("timezone");
            if (wh.isTextual() && !wh.asText().isBlank()) {
                tz = wh.asText();
            } else if (node.path("timezone").isTextual()) {
                tz = node.path("timezone").asText();
            }
        }
        if (tz == null || tz.isBlank()) {
            tz = DEFAULT_TZ;
        }
        try {
            return ZoneId.of(tz);
        } catch (RuntimeException ex) {
            log.warn("Owner 时区无效 owner={} tz={}，回落 {}", ownerId, tz, DEFAULT_TZ);
            return ZoneId.of(DEFAULT_TZ);
        }
    }

    /** 今日（Owner 时区）。 */
    LocalDate today(long ownerId) {
        return LocalDate.now(clock.withZone(zone(ownerId)));
    }

    /** 当日 00:00（Owner 时区）。DST 春季缺口按 ZoneRules 顺延。 */
    static OffsetDateTime atStart(ZoneId zone, LocalDate date) {
        return date.atStartOfDay(zone).toOffsetDateTime();
    }

    /** 当日 10:00（Owner 时区，工作日默认落点）。 */
    static OffsetDateTime atTen(ZoneId zone, LocalDate date) {
        return date.atTime(10, 0).atZone(zone).toOffsetDateTime();
    }

    /** 自动生成开关（owner_settings.followup.autoCreateTasks，缺省 true）。 */
    boolean autoCreateEnabled(long ownerId) {
        OwnerSetting setting = ownerSettingMapper.findByOwner(ownerId);
        if (setting == null || setting.getFollowup() == null) {
            return true;
        }
        JsonNode node = setting.getFollowup().path("autoCreateTasks");
        return !node.isBoolean() || node.asBoolean();
    }

    // ================================================================ 内部：校验

    private static String normalizeKind(String kind) {
        if (kind == null || kind.isBlank()) {
            return "EMAIL";
        }
        String upper = kind.trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(upper)) {
            throw malformed("kind 无效：" + kind + "（EMAIL/CALL/TASK）");
        }
        return upper;
    }

    private static String normalizeOutcome(String outcome) {
        if (outcome == null || outcome.isBlank()) {
            throw malformed("outcome 必填（EMAIL_SENT/CALLED/HANDLED_OUTSIDE/OTHER）");
        }
        String upper = outcome.trim().toUpperCase(Locale.ROOT);
        if (!OUTCOMES.contains(upper)) {
            throw malformed("outcome 无效：" + outcome);
        }
        return upper;
    }

    private static LocalDate parseDate(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw malformed(field + " 必填（YYYY-MM-DD）");
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (RuntimeException ex) {
            throw malformed(field + " 无效：" + raw + "（需要 YYYY-MM-DD）");
        }
    }

    private static BusinessException malformed(String message) {
        return new BusinessException(ErrorKey.MALFORMED_REQUEST, message);
    }

    private static BusinessException validation(String message) {
        return new BusinessException(ErrorKey.VALIDATION_FAILED, message);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorKey.STATE_CONFLICT, message);
    }

    private static BusinessException staleVersion(int currentVersion) {
        return new BusinessException(ErrorKey.STALE_VERSION, "规则版本已变化，请刷新后重试",
                com.pcb.leadintelligence.platform.web.ErrorDetails.of(
                        ErrorKey.STALE_VERSION.name(), Map.of("currentVersion", currentVersion)));
    }
}
