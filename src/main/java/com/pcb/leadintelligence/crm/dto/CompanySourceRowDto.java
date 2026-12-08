package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * {@code CompanySourceRow}：外部来源记录。
 *
 * <p>seedOnly 目前恒为 {@code false}：M1 无真实来源导入任务，来源表由 M2 的
 * 采集任务写入；时间线里 CRM/CSV_IMPORT/MANUAL 事件由审计表推导，不从这里来。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanySourceRowDto {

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

    public CompanySourceRowDto() {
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
}
