package com.pcb.leadintelligence.followup.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code followup_task_history}（迁移 V15，J16）：任务活动历史（审计）。
 *
 * <p>{@code action} ∈ created / rescheduled / paused / resumed / completed / cancelled /
 * auto_stopped；{@code actorLabel} 是展示名（自动停止为 {@code System (auto)}）。
 */
@TableName("followup_task_history")
public class FollowupTaskHistory {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long taskId;

    private String action;

    private Long actorId;

    private String actorLabel;

    private String requestId;

    private String beforeData;

    private String afterData;

    private OffsetDateTime occurredAt;

    public static FollowupTaskHistory create(Long ownerId, Long taskId, String action,
                                             Long actorId, String actorLabel, String requestId,
                                             String beforeData, String afterData) {
        FollowupTaskHistory row = new FollowupTaskHistory();
        row.setOwnerId(ownerId);
        row.setTaskId(taskId);
        row.setAction(action);
        row.setActorId(actorId);
        row.setActorLabel(actorLabel);
        row.setRequestId(requestId);
        row.setBeforeData(beforeData);
        row.setAfterData(afterData);
        row.setOccurredAt(OffsetDateTime.now());
        return row;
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

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public Long getActorId() {
        return actorId;
    }

    public void setActorId(Long actorId) {
        this.actorId = actorId;
    }

    public String getActorLabel() {
        return actorLabel;
    }

    public void setActorLabel(String actorLabel) {
        this.actorLabel = actorLabel;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getBeforeData() {
        return beforeData;
    }

    public void setBeforeData(String beforeData) {
        this.beforeData = beforeData;
    }

    public String getAfterData() {
        return afterData;
    }

    public void setAfterData(String afterData) {
        this.afterData = afterData;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}
