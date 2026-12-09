package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_suppressions}（迁移 V11）：退订/退信/禁止联系抑制表。
 *
 * <p>J13 的预检只读它（API-10.03 检查项 2/3/4）；写入与人工关联由 J14 交付。
 */
@TableName("email_suppressions")
public class EmailSuppression {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String email;

    private String reason;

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

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
