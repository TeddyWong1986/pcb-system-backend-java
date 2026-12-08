package com.pcb.leadintelligence.platform.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * {@code idempotency_records} 持久化实体（迁移 V1）。
 *
 * <p>HTTP DTO 与持久实体分开：本类只服务持久层，不直接出现在 Controller 签名里。
 * {@code responseBody} 以 JSON 文本形式落到 JSONB，重放前再按目标类型反序列化。
 * 用 {@link JsonbTextTypeHandler} 而不是 {@code JacksonTypeHandler}：后者会按字段的
 * {@code String} 类型去反序列化 JSONB，遇到 JSON 对象就抛 {@code MismatchedInputException}，
 * 让「重放」这条路径在响应体是对象时必然 500。
 */
@TableName(value = "idempotency_records", autoResultMap = true)
public class IdempotencyRecord {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String operationId;

    private String idempotencyKey;

    private String method;

    private String path;

    private String requestFingerprint;

    /** IN_PROGRESS / COMPLETED / FAILED（数据库 CHECK 约束兜底）。 */
    private String status;

    private Integer responseStatus;

    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String responseBody;

    private java.time.OffsetDateTime createdAt;

    private java.time.OffsetDateTime expiresAt;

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

    public String getOperationId() {
        return operationId;
    }

    public void setOperationId(String operationId) {
        this.operationId = operationId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public void setRequestFingerprint(String requestFingerprint) {
        this.requestFingerprint = requestFingerprint;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public void setResponseStatus(Integer responseStatus) {
        this.responseStatus = responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public void setResponseBody(String responseBody) {
        this.responseBody = responseBody;
    }

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }
}
