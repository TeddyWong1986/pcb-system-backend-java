package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code crawl_tasks} 持久化实体（迁移 V6，J09 运行基座）。
 *
 * <p>业务字段（任务名、来源、关键词、计数）与运行字段（attempt / due_at / 租约 / 取消 /
 * 终态原因）放在同一张表：抢占、退避和终态判定必须在同一个原子更新里完成，拆表就要两阶段提交。
 *
 * <p>{@code version} 由 SQL 自增而不走 MyBatis-Plus 乐观锁插件：本模块的写路径全是
 * 「带条件的单条 UPDATE」（{@code WHERE lease_token = ? AND attempt = ?}），条件本身就是并发判据，
 * 再叠一层 version 校验只会多一个可能过期的读。
 */
@TableName(value = "crawl_tasks", autoResultMap = true)
public class CrawlTask {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;

    private String taskName;

    private String sourceType;

    private String keyword;

    private String countryCode;

    /** 所属搜索父任务（J11，API-07.02）；独立创建的任务为 null。 */
    private Long searchId;

    /** 来源配置快照（JSONB），由采集 Worker 解释；本层只负责原样存取。 */
    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String config;

    private String status;

    /** 已尝试次数：抢占时 +1，因此「第 1 次执行」看到的是 1。 */
    private Integer attempt;

    private Integer maxAttempts;

    /** 下次可执行时刻；退避写回这里，不另存「重试间隔」。 */
    private OffsetDateTime dueAt;

    private String leaseOwner;

    @TableField(typeHandler = com.pcb.leadintelligence.platform.persistence.UuidTextTypeHandler.class,
            jdbcType = org.apache.ibatis.type.JdbcType.OTHER)
    private String leaseToken;

    private OffsetDateTime leaseExpiresAt;

    /** 非空表示已请求取消；运行中的任务靠它让完成写入失败（取消先落库者胜）。 */
    private OffsetDateTime cancelRequestedAt;

    /** 终态原因：CANCELLED / MAX_ATTEMPTS 等，便于按原因聚合。 */
    private String terminalReason;

    private String lastError;

    private Integer totalFound;

    private Integer importedCount;

    private Integer duplicateCount;

    private Integer failedCount;

    private Long version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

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

    public String getTaskName() {
        return taskName;
    }

    public void setTaskName(String taskName) {
        this.taskName = taskName;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public Long getSearchId() {
        return searchId;
    }

    public void setSearchId(Long searchId) {
        this.searchId = searchId;
    }

    public String getConfig() {
        return config;
    }

    public void setConfig(String config) {
        this.config = config;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public Integer getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(Integer maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public OffsetDateTime getDueAt() {
        return dueAt;
    }

    public void setDueAt(OffsetDateTime dueAt) {
        this.dueAt = dueAt;
    }

    public String getLeaseOwner() {
        return leaseOwner;
    }

    public void setLeaseOwner(String leaseOwner) {
        this.leaseOwner = leaseOwner;
    }

    public String getLeaseToken() {
        return leaseToken;
    }

    public void setLeaseToken(String leaseToken) {
        this.leaseToken = leaseToken;
    }

    public OffsetDateTime getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public void setLeaseExpiresAt(OffsetDateTime leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public OffsetDateTime getCancelRequestedAt() {
        return cancelRequestedAt;
    }

    public void setCancelRequestedAt(OffsetDateTime cancelRequestedAt) {
        this.cancelRequestedAt = cancelRequestedAt;
    }

    public String getTerminalReason() {
        return terminalReason;
    }

    public void setTerminalReason(String terminalReason) {
        this.terminalReason = terminalReason;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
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
