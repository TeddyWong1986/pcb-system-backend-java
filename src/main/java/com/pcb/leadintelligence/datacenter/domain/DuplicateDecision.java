package com.pcb.leadintelligence.datacenter.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * 去重处置决策（duplicate_decisions）：一次处置一个决策，含动作、处置人、结果与合并字段选择，
 * 供来源回溯与审计（API-CONTRACT §3「人工合并后来源和历史可追溯」）。
 */
@TableName(value = "duplicate_decisions", autoResultMap = true)
public class DuplicateDecision {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;
    private Long caseId;
    private String action;
    private OffsetDateTime at;
    private Long byUserId;
    private String note;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String fields;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String result;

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

    public Long getCaseId() {
        return caseId;
    }

    public void setCaseId(Long caseId) {
        this.caseId = caseId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public OffsetDateTime getAt() {
        return at;
    }

    public void setAt(OffsetDateTime at) {
        this.at = at;
    }

    public Long getByUserId() {
        return byUserId;
    }

    public void setByUserId(Long byUserId) {
        this.byUserId = byUserId;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getFields() {
        return fields;
    }

    public void setFields(String fields) {
        this.fields = fields;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }
}
