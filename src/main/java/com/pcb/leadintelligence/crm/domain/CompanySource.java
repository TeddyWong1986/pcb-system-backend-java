package com.pcb.leadintelligence.crm.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 外部来源记录（company_sources，V3 建表）。
 *
 * <p>M1 只有表结构；真实来源记录由 M2 采集任务写入（创建接口会写一条手工来源记录）。
 * 契约 CompanySourceRow 的 rawId/taskId/importId/mergedCompanyId 均为字符串。
 */
@TableName("company_sources")
public class CompanySource {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;
    private Long companyId;
    private String rawId;
    private String sourceType;
    private String sourceLabel;
    private String provider;
    private String sourceUrl;
    private String providerRecordId;
    private Instant collectedAt;
    private String licenseBasis;
    private String link;
    private String taskId;
    private String importId;
    private String status;
    private String mergedCompanyId;
    private Instant createdAt;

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

    public String getRawId() {
        return rawId;
    }

    public void setRawId(String rawId) {
        this.rawId = rawId;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public void setSourceLabel(String sourceLabel) {
        this.sourceLabel = sourceLabel;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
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

    public Instant getCollectedAt() {
        return collectedAt;
    }

    public void setCollectedAt(Instant collectedAt) {
        this.collectedAt = collectedAt;
    }

    public String getLicenseBasis() {
        return licenseBasis;
    }

    public void setLicenseBasis(String licenseBasis) {
        this.licenseBasis = licenseBasis;
    }

    public String getLink() {
        return link;
    }

    public void setLink(String link) {
        this.link = link;
    }

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public String getImportId() {
        return importId;
    }

    public void setImportId(String importId) {
        this.importId = importId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getMergedCompanyId() {
        return mergedCompanyId;
    }

    public void setMergedCompanyId(String mergedCompanyId) {
        this.mergedCompanyId = mergedCompanyId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
