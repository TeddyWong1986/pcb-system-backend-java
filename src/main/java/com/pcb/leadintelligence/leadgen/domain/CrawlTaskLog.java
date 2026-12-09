package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code crawl_task_logs} 持久化实体（J11，API-07.03 的日志抽屉）。
 *
 * <p>只写状态与计数，不写凭据与请求头（SECURITY §3）。{@code attempt} 让日志抽屉能按
 * 「第几次尝试」分组（{@code CrawlLogsResponse.attempts}）。
 */
@TableName("crawl_task_logs")
public class CrawlTaskLog {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long taskId;

    private Integer attempt;

    private OffsetDateTime loggedAt;

    private String level;

    private String message;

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

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public OffsetDateTime getLoggedAt() {
        return loggedAt;
    }

    public void setLoggedAt(OffsetDateTime loggedAt) {
        this.loggedAt = loggedAt;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
