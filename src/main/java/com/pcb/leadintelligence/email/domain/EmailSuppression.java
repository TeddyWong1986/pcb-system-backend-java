package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_suppressions}（迁移 V11；J15 V14 增加 type/note/source/removed_* 列）。
 *
 * <p>退订/退信/禁止联系抑制表。J13 的预检只读它（API-10.03 检查项 2/3/4）；
 * J15 增加写入端点（POST /suppressions）、列表（GET）与人工移除（DELETE）。
 */
@TableName("email_suppressions")
public class EmailSuppression {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    /** 抑制值：type=EMAIL 时为完整地址（已小写），type=DOMAIN 时为域名（已小写，无 @ 前缀）。 */
    private String email;

    /** EMAIL（地址级）或 DOMAIN（域名级）。 */
    private String type;

    private String reason;

    /** 人工备注（UNSUBSCRIBED 时必填，≥3 字符）。 */
    private String note;

    /** 来源（manual / dsn / unsubscribe-link / import）。 */
    private String source;

    private OffsetDateTime createdAt;

    private OffsetDateTime removedAt;

    private String removedBy;

    public static EmailSuppression create(Long ownerId, String email, String reason, String note,
                                          String source) {
        EmailSuppression row = new EmailSuppression();
        row.setOwnerId(ownerId);
        row.setEmail(email);
        row.setReason(reason);
        row.setNote(note);
        row.setSource(source);
        row.setType(email.contains("@") ? "EMAIL" : "DOMAIN");
        row.setCreatedAt(OffsetDateTime.now());
        return row;
    }

    public boolean isRemoved() {
        return removedAt != null;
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

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getRemovedAt() {
        return removedAt;
    }

    public void setRemovedAt(OffsetDateTime removedAt) {
        this.removedAt = removedAt;
    }

    public String getRemovedBy() {
        return removedBy;
    }

    public void setRemovedBy(String removedBy) {
        this.removedBy = removedBy;
    }
}
