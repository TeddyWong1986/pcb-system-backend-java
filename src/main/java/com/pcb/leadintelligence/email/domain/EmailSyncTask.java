package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_sync_tasks}（迁移 V22）：一次 IMAP 同步的台账。
 *
 * <p>计数语义（前端 {@code EmailSyncTask} 直接渲染）：
 * <ul>
 *   <li>{@code found} 本次拉取到的消息数；</li>
 *   <li>{@code newCount} 实际落库的新消息数（去重后）；</li>
 *   <li>{@code matched} / {@code unmatched} 关联结论分布（重复读取不变）；</li>
 *   <li>{@code auto} 自动回复数、{@code bounces} 退信数、{@code duplicates} 重复命中数。</li>
 * </ul>
 *
 * <p>{@code "new"} 是 PostgreSQL 的非保留字列名，SQL 侧加双引号引用。
 */
@TableName("email_sync_tasks")
public class EmailSyncTask {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long accountId;

    /** RUNNING / COMPLETED / FAILED。 */
    private String status;

    private String folder;

    /** 本次同步的起始游标（上次 last_uid）。 */
    private Long fromUid;

    private Integer found;

    @TableField("\"new\"")
    private Integer newCount;

    private Integer matched;

    private Integer unmatched;

    private Integer auto;

    private Integer bounces;

    private Integer duplicates;

    private String error;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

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

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getFolder() {
        return folder;
    }

    public void setFolder(String folder) {
        this.folder = folder;
    }

    public Long getFromUid() {
        return fromUid;
    }

    public void setFromUid(Long fromUid) {
        this.fromUid = fromUid;
    }

    public Integer getFound() {
        return found;
    }

    public void setFound(Integer found) {
        this.found = found;
    }

    public Integer getNewCount() {
        return newCount;
    }

    public void setNewCount(Integer newCount) {
        this.newCount = newCount;
    }

    public Integer getMatched() {
        return matched;
    }

    public void setMatched(Integer matched) {
        this.matched = matched;
    }

    public Integer getUnmatched() {
        return unmatched;
    }

    public void setUnmatched(Integer unmatched) {
        this.unmatched = unmatched;
    }

    public Integer getAuto() {
        return auto;
    }

    public void setAuto(Integer auto) {
        this.auto = auto;
    }

    public Integer getBounces() {
        return bounces;
    }

    public void setBounces(Integer bounces) {
        this.bounces = bounces;
    }

    public Integer getDuplicates() {
        return duplicates;
    }

    public void setDuplicates(Integer duplicates) {
        this.duplicates = duplicates;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(OffsetDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(OffsetDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }
}
