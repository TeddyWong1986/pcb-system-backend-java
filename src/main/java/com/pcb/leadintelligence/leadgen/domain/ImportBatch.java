package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code import_batches} 持久化实体（J11，POST /imports 的落点）。
 *
 * <p>批次是「一批原始记录推进 CRM」的账本：{@code total} 是受理时的计划数，
 * {@code imported} 由单条导入（{@code POST /raw-data/{rawId}/import}）累计回写，
 * 批次页因此能查回逐行结果（契约 §3 数据中心「结果能从批次页查回」）。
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
}
