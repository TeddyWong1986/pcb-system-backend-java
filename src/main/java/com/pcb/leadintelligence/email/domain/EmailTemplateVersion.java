package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_template_versions} 不可变版本账本（迁移 V11）。
 *
 * <p>每次正文/主题变更追加一行；行一旦写入永不更新（审计与回滚依据）。
 * {@code changedFields} 记录本次相对上一版变化的字段名。
 */
@TableName("email_template_versions")
public class EmailTemplateVersion {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long templateId;

    private Integer version;

    private String subject;

    private String body;

    /** JSONB 数组（changed_fields），Java 侧以字符串承载。 */
    private String changedFields;

    private Long createdBy;

    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public String getChangedFields() {
        return changedFields;
    }

    public void setChangedFields(String changedFields) {
        this.changedFields = changedFields;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
