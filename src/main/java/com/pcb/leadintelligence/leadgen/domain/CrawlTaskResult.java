package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.UuidTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code crawl_task_results} 持久化实体（J09，API-04.03）：采集结果的审计落点。
 *
 * <p>唯一键 {@code (task_id, attempt)} 是幂等约束本身：同一作业的同一次尝试只能有一条回执。
 * 重复投递与乱序（旧 attempt 迟到）都撞这条约束，不会覆盖任务的终态计数。
 *
 * <p>{@code event_id} 保留来源事件 ID，用于「样例事件可审计」的回溯：一条结果回执能追到
 * 具体是哪条 Kafka 消息落下的。
 */
@TableName(value = "crawl_task_results", autoResultMap = true)
public class CrawlTaskResult {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long taskId;

    private Long ownerId;

    /** 作业尝试号：与 {@code crawl_tasks.attempt} 对应，旧 attempt 的回执不生效。 */
    private Integer attempt;

    private String status;

    private Integer totalFound;

    private Integer importedCount;

    private Integer duplicateCount;

    private Integer failedCount;

    private String terminalReason;

    @TableField(typeHandler = UuidTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String eventId;

    private OffsetDateTime recordedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getTotalFound() {
        return totalFound;
    }

    public void setTotalFound(Integer totalFound) {
        this.totalFound = totalFound;
    }

    public Integer getImportedCount() {
        return importedCount;
    }

    public void setImportedCount(Integer importedCount) {
        this.importedCount = importedCount;
    }

    public Integer getDuplicateCount() {
        return duplicateCount;
    }

    public void setDuplicateCount(Integer duplicateCount) {
        this.duplicateCount = duplicateCount;
    }

    public Integer getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(Integer failedCount) {
        this.failedCount = failedCount;
    }

    public String getTerminalReason() {
        return terminalReason;
    }

    public void setTerminalReason(String terminalReason) {
        this.terminalReason = terminalReason;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public OffsetDateTime getRecordedAt() {
        return recordedAt;
    }

    public void setRecordedAt(OffsetDateTime recordedAt) {
        this.recordedAt = recordedAt;
    }
}
