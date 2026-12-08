package com.pcb.leadintelligence.auth.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * Owner 账号（表 {@code users}，迁移 {@code V2__owner_accounts_and_sessions.sql}）。
 *
 * <p>M1 单角色 {@link #ROLE_OWNER}：一个 Owner 一个账号，{@code ownerId} 与 {@code id} 相同。
 * 保留独立的 {@code owner_id} 列是为了让业务表的归属列在 M2 拆多租户时不用改。
 *
 * <p>密码只以 {@code password_hash} 形式存在于这里，任何日志、异常消息、DTO 都不得携带它。
 */
@TableName("users")
public class OwnerAccount {

    public static final String ROLE_OWNER = "OWNER";
    public static final String STATE_ACTIVE = "active";
    public static final String STATE_DISABLED = "disabled";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String email;

    private String normalizedEmail;

    private String displayName;

    private String passwordHash;

    private String role;

    private String state;

    private OffsetDateTime passwordChangedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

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

    public String getNormalizedEmail() {
        return normalizedEmail;
    }

    public void setNormalizedEmail(String normalizedEmail) {
        this.normalizedEmail = normalizedEmail;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public OffsetDateTime getPasswordChangedAt() {
        return passwordChangedAt;
    }

    public void setPasswordChangedAt(OffsetDateTime passwordChangedAt) {
        this.passwordChangedAt = passwordChangedAt;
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

    public boolean isActive() {
        return STATE_ACTIVE.equals(state);
    }
}
