package com.pcb.leadintelligence.datacenter.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * 导入批次行级账本（import_batch_rows）：逐行记录新增/关联/疑似重复/跳过/失败及原因，
 * 结果能从批次页查回（API-CONTRACT §3 数据中心完成标准）。
 *
 * <p>{@code outcome}：CREATED / LINKED / REVIEW / SKIPPED / FAILED；
 * {@code values} 保留该行原始值（失败行下载用）。
 */
@TableName(value = "import_batch_rows", autoResultMap = true)
public class ImportBatchRow {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;
    private Long batchId;
    private Integer rowNo;
    private Long rawId;
    private String label;
    private String outcome;
    private String message;
    private Long companyId;
    private Long caseId;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String values;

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

    public Long getBatchId() {
        return batchId;
    }

    public void setBatchId(Long batchId) {
        this.batchId = batchId;
    }

    public Integer getRowNo() {
        return rowNo;
    }

    public void setRowNo(Integer rowNo) {
        this.rowNo = rowNo;
    }

    public Long getRawId() {
        return rawId;
    }

    public void setRawId(Long rawId) {
        this.rawId = rawId;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public Long getCaseId() {
        return caseId;
    }

    public void setCaseId(Long caseId) {
        this.caseId = caseId;
    }

    public String getValues() {
        return values;
    }

    public void setValues(String values) {
        this.values = values;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
