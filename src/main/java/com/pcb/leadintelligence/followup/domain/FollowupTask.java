package com.pcb.leadintelligence.followup.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code followup_tasks}（迁移 V15，J16）：跟进任务。
 *
 * <p>存储态只有 {@code open / completed / cancelled / paused}；DUE/OVERDUE/UPCOMING
 * 是读取时按 Owner 时区从 {@code dueAt} 派生的展示态（API-CONTRACT §4.2：
 * 今日/逾期边界以 Owner 设置的 IANA 时区计算）。
 *
 * <p>{@code stopReason} 记录停止矩阵命中的原因（EMAIL_SUPPRESSED / UNHANDLED_REPLY /
 * BAD_EMAIL_STATUS / NO_CONTACT_EMAIL / STOP_STATUS / COMPANY_ARCHIVED）。
 */
@TableName("followup_tasks")
public class FollowupTask {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long companyId;

    private Long contactId;

    /** EMAIL / CALL / TASK。 */
    private String kind;

    private Long ruleId;

    /** open / completed / cancelled / paused。 */
    private String state;

    private OffsetDateTime dueAt;

    private OffsetDateTime completedAt;

    /** EMAIL_SENT / CALLED / HANDLED_OUTSIDE / OTHER。 */
    private String outcome;

    private String note;

    private String stopReason;

    private OffsetDateTime stoppedAt;

    private Long version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    public static FollowupTask create(Long ownerId, Long companyId, Long contactId, String kind,
                                      Long ruleId, OffsetDateTime dueAt) {
        FollowupTask row = new FollowupTask();
        row.setOwnerId(ownerId);
        row.setCompanyId(companyId);
        row.setContactId(contactId);
        row.setKind(kind);
        row.setRuleId(ruleId);
        row.setState("open");
        row.setDueAt(dueAt);
        row.setVersion(0L);
        row.setCreatedAt(OffsetDateTime.now());
        row.setUpdatedAt(OffsetDateTime.now());
        return row;
    }

    public boolean isOpen() {
        return "open".equals(state);
    }

    public boolean isPaused() {
        return "paused".equals(state);
    }

    public boolean isTerminal() {
        return "completed".equals(state) || "cancelled".equals(state);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public Long getContactId() {
        return contactId;
    }

    public void setContactId(Long contactId) {
        this.contactId = contactId;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public Long getRuleId() {
        return ruleId;
    }

    public void setRuleId(Long ruleId) {
        this.ruleId = ruleId;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public OffsetDateTime getDueAt() {
        return dueAt;
    }

    public void setDueAt(OffsetDateTime dueAt) {
        this.dueAt = dueAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(OffsetDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getStopReason() {
        return stopReason;
    }

    public void setStopReason(String stopReason) {
        this.stopReason = stopReason;
    }

    public OffsetDateTime getStoppedAt() {
        return stoppedAt;
    }

    public void setStoppedAt(OffsetDateTime stoppedAt) {
        this.stoppedAt = stoppedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
