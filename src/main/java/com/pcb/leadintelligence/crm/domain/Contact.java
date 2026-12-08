package com.pcb.leadintelligence.crm.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code contacts} 持久化实体（迁移 V1 + V4 增量列）。HTTP DTO 与持久实体分开。
 *
 * <p>{@code companyName}/{@code companyArchived}/{@code crossCompanyEmail} 是列表查询的
 * 派生列（JOIN companies 与按邮箱聚合的其他公司），只读不写，{@code @TableField(exist = false)}。
 */
@TableName("contacts")
public class Contact {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long companyId;

    private String fullName;

    private String firstName;

    private String lastName;

    private String jobTitle;

    private String department;

    private String email;

    private String emailStatus;

    private String phone;

    private String linkedinUrl;

    private String country;

    private String source;

    private String sourceUrl;

    private Long version;

    private OffsetDateTime archivedAt;

    private String archivedReason;

    private String archivedBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    /** 派生：所属公司名（归档公司也返回）。 */
    @TableField(exist = false)
    private String companyName;

    /** 派生：所属公司是否已归档。 */
    @TableField(exist = false)
    private Boolean companyArchived;

    /** 派生：同一邮箱出现在其他公司的公司 ID 列表（逗号分隔，服务层拆分）。 */
    @TableField(exist = false)
    private String crossCompanyEmail;

    /** 派生：所属公司 lead_status，用于联系资格判定。 */
    @TableField(exist = false)
    private String companyLeadStatus;

    /** 派生：所属公司 country_code，新建联系人时继承国家。 */
    @TableField(exist = false)
    private String companyCountryCode;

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

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public void setJobTitle(String jobTitle) {
        this.jobTitle = jobTitle;
    }

    public String getDepartment() {
        return department;
    }

    public void setDepartment(String department) {
        this.department = department;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getEmailStatus() {
        return emailStatus;
    }

    public void setEmailStatus(String emailStatus) {
        this.emailStatus = emailStatus;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getLinkedinUrl() {
        return linkedinUrl;
    }

    public void setLinkedinUrl(String linkedinUrl) {
        this.linkedinUrl = linkedinUrl;
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public OffsetDateTime getArchivedAt() {
        return archivedAt;
    }

    public void setArchivedAt(OffsetDateTime archivedAt) {
        this.archivedAt = archivedAt;
    }

    public String getArchivedReason() {
        return archivedReason;
    }

    public void setArchivedReason(String archivedReason) {
        this.archivedReason = archivedReason;
    }

    public String getArchivedBy() {
        return archivedBy;
    }

    public void setArchivedBy(String archivedBy) {
        this.archivedBy = archivedBy;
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

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }

    public Boolean getCompanyArchived() {
        return companyArchived;
    }

    public void setCompanyArchived(Boolean companyArchived) {
        this.companyArchived = companyArchived;
    }

    public String getCrossCompanyEmail() {
        return crossCompanyEmail;
    }

    public void setCrossCompanyEmail(String crossCompanyEmail) {
        this.crossCompanyEmail = crossCompanyEmail;
    }

    public String getCompanyLeadStatus() {
        return companyLeadStatus;
    }

    public void setCompanyLeadStatus(String companyLeadStatus) {
        this.companyLeadStatus = companyLeadStatus;
    }

    public String getCompanyCountryCode() {
        return companyCountryCode;
    }

    public void setCompanyCountryCode(String companyCountryCode) {
        this.companyCountryCode = companyCountryCode;
    }
}
