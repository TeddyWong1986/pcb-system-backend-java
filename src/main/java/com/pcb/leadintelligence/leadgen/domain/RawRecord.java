package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code raw_data} 持久化实体（J11，API-07.04 数据中心）。
 *
 * <p>采集结果的权威副本：采集进程不直接写 CRM，原始记录先落本表（带来源平台、来源 URL、
 * 外部记录 ID、关键词、采集时间与许可依据），人工或导入动作才把记录推进 companies。
 * 唯一键 {@code (task_id, provider_record_id)} 让同一条外部记录的重复投递只保留一份。
 *
 * <p>{@code payload} 是上游返回的原始 JSON（B 采集器原样保存，不做规范化覆盖——
 * 「原始记录保持可追溯，规范化永不覆盖它」）。
 */
@TableName(value = "raw_data", autoResultMap = true)
public class RawRecord {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;

    private Long taskId;

    private Long searchId;

    private Long resultId;

    private String provider;

    private String sourceType;

    private String sourceUrl;

    private String providerRecordId;

    private String keyword;

    private String countryCode;

    private OffsetDateTime collectedAt;

    private String licenseBasis;

    private String idempotencyKey;

    private String processingStatus;

    private Long companyId;

    /** 上游原始 JSON（JSONB），原样保存。 */
    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String payload;

    private OffsetDateTime createdAt;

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

    public Long getSearchId() {
        return searchId;
    }

    public void setSearchId(Long searchId) {
        this.searchId = searchId;
    }

    public Long getResultId() {
        return resultId;
    }

    public void setResultId(Long resultId) {
        this.resultId = resultId;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public String getProviderRecordId() {
        return providerRecordId;
    }

    public void setProviderRecordId(String providerRecordId) {
        this.providerRecordId = providerRecordId;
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

    public OffsetDateTime getCollectedAt() {
        return collectedAt;
    }

    public void setCollectedAt(OffsetDateTime collectedAt) {
        this.collectedAt = collectedAt;
    }

    public String getLicenseBasis() {
        return licenseBasis;
    }

    public void setLicenseBasis(String licenseBasis) {
        this.licenseBasis = licenseBasis;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getProcessingStatus() {
        return processingStatus;
    }

    public void setProcessingStatus(String processingStatus) {
        this.processingStatus = processingStatus;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
