package com.pcb.leadintelligence.datacenter.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * 人工去重复核（duplicate_review_cases）。
 *
 * <p>{@code type}：{@code INCOMING}（导入流：新原始记录 vs 已有公司）/
 * {@code CRM_PAIR}（CRM 内两家公司）。{@code a}/{@code b} 为处置时的双方快照，
 * {@code a_company_id}/{@code b_raw_id}/{@code b_company_id} 保留回溯指针。
 */
@TableName(value = "duplicate_review_cases", autoResultMap = true)
public class DuplicateReviewCase {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;
    private String type;
    private String status;
    private Integer score;
    private String confidence;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String evidence;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String a;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String b;

    private Long aCompanyId;
    private Long bRawId;
    private Long bCompanyId;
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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        this.score = score;
    }

    public String getConfidence() {
        return confidence;
    }

    public void setConfidence(String confidence) {
        this.confidence = confidence;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public String getA() {
        return a;
    }

    public void setA(String a) {
        this.a = a;
    }

    public String getB() {
        return b;
    }

    public void setB(String b) {
        this.b = b;
    }

    public Long getACompanyId() {
        return aCompanyId;
    }

    public void setACompanyId(Long aCompanyId) {
        this.aCompanyId = aCompanyId;
    }

    public Long getBRawId() {
        return bRawId;
    }

    public void setBRawId(Long bRawId) {
        this.bRawId = bRawId;
    }

    public Long getBCompanyId() {
        return bCompanyId;
    }

    public void setBCompanyId(Long bCompanyId) {
        this.bCompanyId = bCompanyId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
