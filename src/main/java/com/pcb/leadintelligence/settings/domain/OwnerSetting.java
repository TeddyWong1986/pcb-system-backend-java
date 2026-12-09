package com.pcb.leadintelligence.settings.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code owner_settings} 持久化实体（迁移 V8）。HTTP DTO 与持久实体分开。
 *
 * <p>三节设置以 JSONB 存；非表列 {@code sections} 是读取侧合并后的视图，导出/审计不直接用它。
 */
@TableName(value = "owner_settings", autoResultMap = true)
public class OwnerSetting {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long version;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode general;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode followup;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode ai;

    private java.time.OffsetDateTime updatedAt;

    private Long updatedBy;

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

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public JsonNode getGeneral() {
        return general;
    }

    public void setGeneral(JsonNode general) {
        this.general = general;
    }

    public JsonNode getFollowup() {
        return followup;
    }

    public void setFollowup(JsonNode followup) {
        this.followup = followup;
    }

    public JsonNode getAi() {
        return ai;
    }

    public void setAi(JsonNode ai) {
        this.ai = ai;
    }

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(Long updatedBy) {
        this.updatedBy = updatedBy;
    }
}
