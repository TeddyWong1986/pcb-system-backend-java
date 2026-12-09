package com.pcb.leadintelligence.settings.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code credential_vault} 持久化实体（迁移 V8）。
 *
 * <p>{@code ciphertext} 是 AES-256-GCM 密文（Base64），只在服务层解密给被授权的模块使用；
 * HTTP 层只暴露 {@code maskedHint}。
 */
@TableName("credential_vault")
public class CredentialEntry {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    /** 模块作用域：leadgen / smtp / imap / ai …（数据源凭据由 J11 接入同一张表）。 */
    private String scope;

    /** 模块内稳定引用（如 {@code api-key}、{@code source:google}}）。 */
    private String referenceKey;

    private String ciphertext;

    private Integer keyVersion;

    private String maskedHint;

    private java.time.OffsetDateTime createdAt;

    private java.time.OffsetDateTime rotatedAt;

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

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getReferenceKey() {
        return referenceKey;
    }

    public void setReferenceKey(String referenceKey) {
        this.referenceKey = referenceKey;
    }

    public String getCiphertext() {
        return ciphertext;
    }

    public void setCiphertext(String ciphertext) {
        this.ciphertext = ciphertext;
    }

    public Integer getKeyVersion() {
        return keyVersion;
    }

    public void setKeyVersion(Integer keyVersion) {
        this.keyVersion = keyVersion;
    }

    public String getMaskedHint() {
        return maskedHint;
    }

    public void setMaskedHint(String maskedHint) {
        this.maskedHint = maskedHint;
    }

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public java.time.OffsetDateTime getRotatedAt() {
        return rotatedAt;
    }

    public void setRotatedAt(java.time.OffsetDateTime rotatedAt) {
        this.rotatedAt = rotatedAt;
    }
}
