package com.pcb.leadintelligence.followup.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code followup_rules}（迁移 V15，J16）：跟进计划步骤（EMAIL-FLOW §11）。
 *
 * <p>{@code orderNo} 是步骤序号（0 = 首封出站邮件当天），{@code delayDays} 是相对首封
 * 出站邮件的间隔天数；{@code version} 是规则版本（乐观锁，保存冲突 409）。
 */
@TableName("followup_rules")
public class FollowupRule {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String name;

    private Integer orderNo;

    private Integer delayDays;

    /** EMAIL / CALL / TASK。 */
    private String kind;

    private Long templateId;

    private Boolean enabled;

    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    public static FollowupRule create(Long ownerId, String name, int orderNo, int delayDays,
                                      String kind, Long templateId, boolean enabled) {
        FollowupRule row = new FollowupRule();
        row.setOwnerId(ownerId);
        row.setName(name);
        row.setOrderNo(orderNo);
        row.setDelayDays(delayDays);
        row.setKind(kind);
        row.setTemplateId(templateId);
        row.setEnabled(enabled);
        row.setVersion(1);
        row.setCreatedAt(OffsetDateTime.now());
        row.setUpdatedAt(OffsetDateTime.now());
        return row;
    }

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(Integer orderNo) {
        this.orderNo = orderNo;
    }

    public Integer getDelayDays() {
        return delayDays;
    }

    public void setDelayDays(Integer delayDays) {
        this.delayDays = delayDays;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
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
