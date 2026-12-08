package com.pcb.leadintelligence.platform.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code companies} 持久化实体（迁移 V1）。HTTP DTO 与持久实体分开。
 */
@TableName("companies")
public class Company {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private String companyName;

    private String normalizedName;

    private String legalName;

    private String website;

    private String domain;

    private String countryCode;

    private String countryName;

    private String city;

    private String address;

    private String industry;

    private String companyType;

    private String employeeSize;

    private java.math.BigDecimal annualRevenue;

    private String currency;

    private String description;

    private String products;

    private Boolean pcbRelated;

    private Integer leadScore;

    private String leadGrade;

    private String leadStatus;

    private String state;

    private Long version;

    private String region;

    private String email;

    private String source;

    private String sourceLabel;

    private String revenuePeriod;

    private String revenueSource;

    private String archivedBy;

    private Long mergedInto;

    private java.time.OffsetDateTime lastContactAt;

    private java.time.OffsetDateTime nextFollowupAt;

    private Integer completeness;

    private java.time.OffsetDateTime archivedAt;

    private String archivedReason;

    private java.time.OffsetDateTime createdAt;

    private java.time.OffsetDateTime updatedAt;

    /** 非表列：列表查询按页聚合的联系人数（排除归档）。 */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private Integer contactCount;

    /** 非表列：列表查询按页聚合的未归档跟进行数（M3 前恒为 0）。 */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private Integer openFollowups;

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

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }

    public String getNormalizedName() {
        return normalizedName;
    }

    public void setNormalizedName(String normalizedName) {
        this.normalizedName = normalizedName;
    }

    public String getLegalName() {
        return legalName;
    }

    public void setLegalName(String legalName) {
        this.legalName = legalName;
    }

    public String getWebsite() {
        return website;
    }

    public void setWebsite(String website) {
        this.website = website;
    }

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getCountryName() {
        return countryName;
    }

    public void setCountryName(String countryName) {
        this.countryName = countryName;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getIndustry() {
        return industry;
    }

    public void setIndustry(String industry) {
        this.industry = industry;
    }

    public String getCompanyType() {
        return companyType;
    }

    public void setCompanyType(String companyType) {
        this.companyType = companyType;
    }

    public String getEmployeeSize() {
        return employeeSize;
    }

    public void setEmployeeSize(String employeeSize) {
        this.employeeSize = employeeSize;
    }

    public java.math.BigDecimal getAnnualRevenue() {
        return annualRevenue;
    }

    public void setAnnualRevenue(java.math.BigDecimal annualRevenue) {
        this.annualRevenue = annualRevenue;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getProducts() {
        return products;
    }

    public void setProducts(String products) {
        this.products = products;
    }

    public Boolean getPcbRelated() {
        return pcbRelated;
    }

    public void setPcbRelated(Boolean pcbRelated) {
        this.pcbRelated = pcbRelated;
    }

    public Integer getLeadScore() {
        return leadScore;
    }

    public void setLeadScore(Integer leadScore) {
        this.leadScore = leadScore;
    }

    public String getLeadGrade() {
        return leadGrade;
    }

    public void setLeadGrade(String leadGrade) {
        this.leadGrade = leadGrade;
    }

    public String getLeadStatus() {
        return leadStatus;
    }

    public void setLeadStatus(String leadStatus) {
        this.leadStatus = leadStatus;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public java.time.OffsetDateTime getArchivedAt() {
        return archivedAt;
    }

    public void setArchivedAt(java.time.OffsetDateTime archivedAt) {
        this.archivedAt = archivedAt;
    }

    public String getArchivedReason() {
        return archivedReason;
    }

    public void setArchivedReason(String archivedReason) {
        this.archivedReason = archivedReason;
    }

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public void setSourceLabel(String sourceLabel) {
        this.sourceLabel = sourceLabel;
    }

    public String getRevenuePeriod() {
        return revenuePeriod;
    }

    public void setRevenuePeriod(String revenuePeriod) {
        this.revenuePeriod = revenuePeriod;
    }

    public String getRevenueSource() {
        return revenueSource;
    }

    public void setRevenueSource(String revenueSource) {
        this.revenueSource = revenueSource;
    }

    public String getArchivedBy() {
        return archivedBy;
    }

    public void setArchivedBy(String archivedBy) {
        this.archivedBy = archivedBy;
    }

    public Long getMergedInto() {
        return mergedInto;
    }

    public void setMergedInto(Long mergedInto) {
        this.mergedInto = mergedInto;
    }

    public java.time.OffsetDateTime getLastContactAt() {
        return lastContactAt;
    }

    public void setLastContactAt(java.time.OffsetDateTime lastContactAt) {
        this.lastContactAt = lastContactAt;
    }

    public java.time.OffsetDateTime getNextFollowupAt() {
        return nextFollowupAt;
    }

    public void setNextFollowupAt(java.time.OffsetDateTime nextFollowupAt) {
        this.nextFollowupAt = nextFollowupAt;
    }

    public Integer getCompleteness() {
        return completeness;
    }

    public void setCompleteness(Integer completeness) {
        this.completeness = completeness;
    }

    public Integer getContactCount() {
        return contactCount;
    }

    public void setContactCount(Integer contactCount) {
        this.contactCount = contactCount;
    }

    public Integer getOpenFollowups() {
        return openFollowups;
    }

    public void setOpenFollowups(Integer openFollowups) {
        this.openFollowups = openFollowups;
    }
}
