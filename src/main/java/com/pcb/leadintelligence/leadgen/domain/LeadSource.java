package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code lead_sources} 持久化实体（J11，API-07.01）。
 *
 * <p>能力标签（IMPLEMENTED/CONFIGURED/CONNECTED/VERIFIED/NOT_CONFIGURED/BLOCKED）不落库：
 * 由 enabled + 配置完整度 + 试连/运行证据在读取时推导（DATA-SOURCE.md §2「标签是配置状态，
 * 不是测试结论」）。落库的只有证据列（{@code last_test_*} / {@code last_run_*}），
 * 这样「试连过一次就永久 CONNECTED」的漂移不可能发生。
 *
 * <p>{@code credentialCipher} 存 AES-256-GCM 密文（CredentialCipher），任何读取路径都不返回明文；
 * 对外只给 {@code credentialHint}（末 4 位）与不透明引用 {@code credentialRef}。
 */
@TableName(value = "lead_sources", autoResultMap = true)
public class LeadSource {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;

    private String name;

    private String type;

    private String provider;

    private String license;

    /** AES-GCM 密文（Base64）；为 null 表示未配置凭据。 */
    private String credentialCipher;

    /** 脱敏提示 ••••1234，由密文对应明文生成；只出现在读取视图里。 */
    private String credentialHint;

    private Integer rateLimit;

    /** 作用域说明（JSONB 文本），由采集器解释。 */
    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String scope;

    private String note;

    private Boolean enabled;

    private OffsetDateTime lastTestAt;

    private String lastTestResult;

    private String lastTestMessage;

    private OffsetDateTime lastRunAt;

    private String lastRunStatus;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getLicense() {
        return license;
    }

    public void setLicense(String license) {
        this.license = license;
    }

    public String getCredentialCipher() {
        return credentialCipher;
    }

    public void setCredentialCipher(String credentialCipher) {
        this.credentialCipher = credentialCipher;
    }

    public String getCredentialHint() {
        return credentialHint;
    }

    public void setCredentialHint(String credentialHint) {
        this.credentialHint = credentialHint;
    }

    public Integer getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(Integer rateLimit) {
        this.rateLimit = rateLimit;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public OffsetDateTime getLastTestAt() {
        return lastTestAt;
    }

    public void setLastTestAt(OffsetDateTime lastTestAt) {
        this.lastTestAt = lastTestAt;
    }

    public String getLastTestResult() {
        return lastTestResult;
    }

    public void setLastTestResult(String lastTestResult) {
        this.lastTestResult = lastTestResult;
    }

    public String getLastTestMessage() {
        return lastTestMessage;
    }

    public void setLastTestMessage(String lastTestMessage) {
        this.lastTestMessage = lastTestMessage;
    }

    public OffsetDateTime getLastRunAt() {
        return lastRunAt;
    }

    public void setLastRunAt(OffsetDateTime lastRunAt) {
        this.lastRunAt = lastRunAt;
    }

    public String getLastRunStatus() {
        return lastRunStatus;
    }

    public void setLastRunStatus(String lastRunStatus) {
        this.lastRunStatus = lastRunStatus;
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
