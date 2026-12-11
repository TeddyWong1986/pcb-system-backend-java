package com.pcb.leadintelligence.followup.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 跟进模块 DTO（J16）。
 *
 * <p>字段名与 Vue src/api/modules/followup.ts 的类型逐一对齐（camelCase JSON）：
 * dueAt 一律 epoch 毫秒（前端 dayjs 直接消费），stoppedAt/completedAt 为 ISO 8601 字符串。
 */
public final class FollowupDtos {

    private FollowupDtos() {
    }

    /** 列表行（followups / followups/today / followups/overdue / 公司详情 Tab 共用）。 */
    public record TaskView(@JsonSerialize(using = ToStringSerializer.class) Long id,
                           @JsonSerialize(using = ToStringSerializer.class) Long companyId,
                           String companyName, String companyGrade,
                           String countryCode, boolean companyArchived,
                           @JsonSerialize(using = ToStringSerializer.class) Long contactId,
                           String contactName, String contactEmail, String contactEmailStatus,
                           String kind, @JsonSerialize(using = ToStringSerializer.class) Long ruleId,
                           String ruleName, String type,
                           long dueAt, String display, String state, String stopReason,
                           OffsetDateTime stoppedAt, OffsetDateTime completedAt, String outcome,
                           String note, int overdueDays,
                           RelatedEmail relatedEmail, boolean canSend) {
    }

    /** 关联发信（EMAIL 任务完成 EMAIL_SENT 时的证据）。 */
    public record RelatedEmail(@JsonSerialize(using = ToStringSerializer.class) Long id,
                               String subject, OffsetDateTime at, String status) {
    }

    /**
     * 详情/动作响应（/followups/{id}、POST/PUT/POST .../pause|cancel）：平铺 FollowupTaskFull。
     *
     * <p>Vue {@code FollowupTaskFull} = FollowupTask 全字段 + history + blockers + rule，
     * 不是包一层 {@code {task: ...}}（与 mock handlers/followup.ts 一致）。
     */
    public record FollowupTaskFull(@JsonSerialize(using = ToStringSerializer.class) Long id,
                                   @JsonSerialize(using = ToStringSerializer.class) Long companyId,
                                   String companyName, String companyGrade,
                                   String countryCode, boolean companyArchived,
                                   @JsonSerialize(using = ToStringSerializer.class) Long contactId,
                                   String contactName, String contactEmail,
                                   String contactEmailStatus,
                                   String kind,
                                   @JsonSerialize(using = ToStringSerializer.class) Long ruleId,
                                   String ruleName, String type,
                                   long dueAt, String display, String state, String stopReason,
                                   OffsetDateTime stoppedAt, OffsetDateTime completedAt,
                                   String outcome, String note, int overdueDays,
                                   RelatedEmail relatedEmail, boolean canSend,
                                   List<HistoryItem> history, List<String> blockers,
                                   RuleView rule) {
    }

    public record RuleView(@JsonSerialize(using = ToStringSerializer.class) Long id, String name,
                           int delayDays, String kind, boolean enabled) {
    }

    /** 统计卡（一条聚合查询）。 */
    public record Stats(long dueToday, long overdue, long next7, long completed7,
                        long completedToday, long paused, long open) {
    }

    /** 列表响应（records/total/page/size/stats）。 */
    public record FollowupListResponse(List<TaskView> records, long total, int page, int size,
                                       Stats stats) {
    }

    /** 日历（月视图，days 按 YYYY-MM-DD 稀疏键；Vue FollowupCalendar.days 为 Record）。 */
    public record FollowupCalendar(String month,
                                   Map<String, CalendarDayCell> days) {
    }

    public record CalendarDayCell(long open, long overdue, long completed, long paused) {
    }

    /** 活动历史条目（Vue FollowupHistoryItem）。 */
    public record HistoryItem(OffsetDateTime at, Long companyId, String companyName,
                              String contactName, Long taskId, String type, String event,
                              String detail, String by) {
    }

    /** 历史响应（records/total/page/size/counts）。 */
    public record HistoryResponse(List<HistoryItem> records, long total, int page, int size,
                                  EventCounts counts) {
    }

    public record EventCounts(long all, long created, long completed, long rescheduled,
                              long paused, long resumed, long cancelled, long auto) {
    }

    /** 跟进规则视图（含模板与计数，一条 JOIN 聚合查询）。 */
    public record FollowupRuleView(@JsonSerialize(using = ToStringSerializer.class) Long id,
                                   String name, int order, int delayDays, String kind,
                                   @JsonSerialize(using = ToStringSerializer.class) Long templateId,
                                   String templateName, boolean templateEnabled,
                                   int templateVersion, boolean enabled, long version,
                                   long openTasks, long completedTasks,
                                   OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /** /followup-rules 响应（Vue RulesResponse；openTasksKept/disabled/deleted 为删除降级时回传）。 */
    public record RulesResponse(List<FollowupRuleView> records, long version,
                               OffsetDateTime updatedAt, List<RuleHistory> history,
                               List<StopCondition> stopConditions, List<TemplateOption> templates,
                               String today, Long openTasksKept, Boolean disabled,
                               Boolean deleted) {
    }

    public record RuleHistory(OffsetDateTime at, String event, String detail) {
    }

    /**
     * 停止矩阵条目（EMAIL-FLOW §12；condition/effect 为人读英文，tbd 为待决标记字符串，
     * 与 Vue FollowupStopCondition / mock STOP_MATRIX 逐字段对齐）。
     */
    public record StopCondition(String condition, String effect, String tbd) {
    }

    public record TemplateOption(Long id, String name, String category, int version) {
    }

    /** 手动创建任务（POST /followups）。dueAt 为 YYYY-MM-DD（按 Owner 时区当日 10:00 落点）。 */
    public record CreateFollowupRequest(Long companyId, Long contactId, String kind,
                                        String dueAt, String note) {
    }

    /** 改期（PUT /followups/{id}）。dueAt 为 YYYY-MM-DD。 */
    public record RescheduleRequest(String dueAt, String reason) {
    }

    /** 完成（F7：outcome + scheduleNext 幂等）。 */
    public record CompleteRequest(String outcome, String note, Boolean scheduleNext) {
    }

    public record PauseRequest(String reason) {
    }

    public record CancelRequest(String reason) {
    }

    /** 批量（reschedule / pause）。dueAt 为 YYYY-MM-DD（缺省=明日 10:00）。 */
    public record BulkRequest(List<Long> ids, String action, String dueAt, String reason) {
    }

    public record BulkFailure(Long id, int status, String message) {
    }

    public record BulkResult(int done, List<BulkFailure> failed) {
    }

    /** 规则批量新增步骤（POST /followup-rules）。 */
    public record RuleStepRequest(String name, int delayDays, String kind, Long templateId,
                                  Boolean enabled) {
    }

    public record RuleCreateRequest(List<RuleStepRequest> steps) {
    }

    /** 规则更新（乐观锁 version 必填；day-0 步骤不可编辑）。 */
    public record UpdateRuleRequest(String name, Integer orderNo, Integer delayDays, String kind,
                                    Long templateId, Boolean enabled, long version) {
    }

    /** 完成响应（F7）：task（平铺）+ 幂等生成的下一步。 */
    public record CompleteResult(FollowupTaskFull task, NextView next) {
    }

    /** 生成的下一步（dueAt 为 epoch ms；ruleId 按 Vue 契约序列化为字符串）。 */
    public record NextView(Long id, @JsonSerialize(using = ToStringSerializer.class) Long ruleId,
                           String ruleName, long dueAt) {
    }

    /** 恢复响应（F4）：movedToToday = 逾期任务被挪回今天 10:00。 */
    public record ResumeResult(FollowupTaskFull task, boolean movedToToday) {
    }
}
