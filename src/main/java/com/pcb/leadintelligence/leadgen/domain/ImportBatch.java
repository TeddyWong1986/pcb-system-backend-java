package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code import_batches} 持久化实体（J11 受理 + J12 批次账本）。
 *
 * <p>批次是「一批原始记录推进 CRM」的账本：{@code total} 是受理时的计划数，
 * {@code imported} 由单条导入（{@code POST /raw-data/{rawId}/import}）累计回写；
 * J12 增加 created/linked/review/skipped/failed 逐行结果汇总与 status/ruleVersion
 * （批次页因此能查回逐行结果，契约 §3 数据中心「结果能从批次页查回」）。
 */
@TableName("import_batches")
public class ImportBatch {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;

    private String type;

    private String label;

    private Integer total;

    private Integer imported;

    private OffsetDateTime createdAt;

    // ---- J12 批次账本扩展：逐行结果汇总（import_batch_rows 聚合） ----

    private Integer created;

    private Integer linked;

    private Integer review;

    private Integer skipped;

    private Integer failed;

    private String status;

    private String ruleVersion;

    // ---- V10/V18 账本扩展：文件与来源口径（导入历史页展示） ----

    private String fileName;

    private String entity;

    private String source;

    private String license;

    private String delimiter;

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

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public Integer getTotal() {
        return total;
    }

    public void setTotal(Integer total) {
        this.total = total;
    }

    public Integer getImported() {
        return imported;
    }

    public void setImported(Integer imported) {
        this.imported = imported;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public Integer getCreated() {
        return created;
    }

    public void setCreated(Integer created) {
        this.created = created;
    }

    public Integer getLinked() {
        return linked;
    }

    public void setLinked(Integer linked) {
        this.linked = linked;
    }

    public Integer getReview() {
        return review;
    }

    public void setReview(Integer review) {
        this.review = review;
    }

    public Integer getSkipped() {
        return skipped;
    }

    public void setSkipped(Integer skipped) {
        this.skipped = skipped;
    }

    public Integer getFailed() {
        return failed;
    }

    public void setFailed(Integer failed) {
        this.failed = failed;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRuleVersion() {
        return ruleVersion;
    }

    public void setRuleVersion(String ruleVersion) {
        this.ruleVersion = ruleVersion;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getEntity() {
        return entity;
    }

    public void setEntity(String entity) {
        this.entity = entity;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getLicense() {
        return license;
    }

    public void setLicense(String license) {
        this.license = license;
    }

    public String getDelimiter() {
        return delimiter;
    }

    public void setDelimiter(String delimiter) {
        this.delimiter = delimiter;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(OffsetDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }
}
