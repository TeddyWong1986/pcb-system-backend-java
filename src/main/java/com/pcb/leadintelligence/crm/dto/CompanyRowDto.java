package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.platform.persistence.entity.Company;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * {@code CompanyRow}（契约 required 全 37 字段，未知为 null）。
 *
 * <p>全局 {@code default-property-inclusion: non_null} 会丢掉 null 字段，而契约要求
 * 「所有字段恒出现」，所以这里显式 {@link JsonInclude.Include#ALWAYS}。
 *
 * <p>形状差异对齐契约：{@code id}/{@code mergedInto} 为字符串（D-M1-05），
 * {@code annualRevenue} 为十进制字符串（D-M1-08），时刻为 ISO 8601 UTC。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyRowDto {

    private String id;
    private String companyName;
    private String legalName;
    private String website;
    private String domain;
    private String countryCode;
    private String countryName;
    private String region;
    private String city;
    private String address;
    private String industry;
    private String companyType;
    private String employeeSize;
    private String annualRevenue;
    private String revenueCurrency;
    private String revenuePeriod;
    private String revenueSource;
    private String products;
    private String description;
    private Boolean pcbRelated;
    private Integer leadScore;
    private String leadGrade;
    private String leadStatus;
    private String source;
    private String sourceLabel;
    private Integer contacts;
    private OffsetDateTime lastContactAt;
    private OffsetDateTime nextFollowupAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private Integer completeness;
    private Long version;
    private Boolean archived;
    private OffsetDateTime archivedAt;
    private String archivedBy;
    private String mergedInto;
    private String archiveReason;
    private Integer openFollowups;
    private String email;

    public CompanyRowDto() {
    }

    public static CompanyRowDto from(Company company, int contactCount) {
        CompanyRowDto dto = new CompanyRowDto();
        dto.id = company.getId() == null ? null : String.valueOf(company.getId());
        dto.companyName = company.getCompanyName();
        dto.legalName = company.getLegalName();
        dto.website = company.getWebsite();
        dto.domain = company.getDomain();
        dto.countryCode = company.getCountryCode();
        dto.countryName = company.getCountryName();
        dto.region = company.getRegion();
        dto.city = company.getCity();
        dto.address = company.getAddress();
        dto.industry = company.getIndustry();
        dto.companyType = company.getCompanyType();
        dto.employeeSize = company.getEmployeeSize();
        dto.annualRevenue = company.getAnnualRevenue() == null ? null
                : company.getAnnualRevenue().setScale(2, BigDecimal.ROUND_UNNECESSARY).toPlainString();
        dto.revenueCurrency = company.getCurrency();
        dto.revenuePeriod = company.getRevenuePeriod();
        dto.revenueSource = company.getRevenueSource();
        dto.products = company.getProducts();
        dto.description = company.getDescription();
        dto.pcbRelated = company.getPcbRelated();
        dto.leadScore = company.getLeadScore();
        dto.leadGrade = company.getLeadGrade() == null ? "UNKNOWN" : company.getLeadGrade();
        dto.leadStatus = company.getLeadStatus();
        dto.source = company.getSource();
        dto.sourceLabel = company.getSourceLabel();
        dto.contacts = contactCount;
        dto.lastContactAt = company.getLastContactAt();
        dto.nextFollowupAt = company.getNextFollowupAt();
        dto.createdAt = company.getCreatedAt();
        dto.updatedAt = company.getUpdatedAt();
        dto.completeness = company.getCompleteness();
        dto.version = company.getVersion();
        dto.archived = company.getArchivedAt() != null;
        dto.archivedAt = company.getArchivedAt();
        dto.archivedBy = company.getArchivedBy();
        dto.mergedInto = company.getMergedInto() == null ? null : String.valueOf(company.getMergedInto());
        dto.archiveReason = company.getArchivedReason();
        // 跟进行在 M3 才落表；M1 契约固定 0，不编造数字。
        dto.openFollowups = 0;
        dto.email = company.getEmail();
        return dto;
    }

    public String getId() {
        return id;
    }

    public String getCompanyName() {
        return companyName;
    }

    public String getLegalName() {
        return legalName;
    }

    public String getWebsite() {
        return website;
    }

    public String getDomain() {
        return domain;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public String getCountryName() {
        return countryName;
    }

    public String getRegion() {
        return region;
    }

    public String getCity() {
        return city;
    }

    public String getAddress() {
        return address;
    }

    public String getIndustry() {
        return industry;
    }

    public String getCompanyType() {
        return companyType;
    }

    public String getEmployeeSize() {
        return employeeSize;
    }

    public String getAnnualRevenue() {
        return annualRevenue;
    }

    public String getRevenueCurrency() {
        return revenueCurrency;
    }

    public String getRevenuePeriod() {
        return revenuePeriod;
    }

    public String getRevenueSource() {
        return revenueSource;
    }

    public String getProducts() {
        return products;
    }

    public String getDescription() {
        return description;
    }

    public Boolean getPcbRelated() {
        return pcbRelated;
    }

    public Integer getLeadScore() {
        return leadScore;
    }

    public String getLeadGrade() {
        return leadGrade;
    }

    public String getLeadStatus() {
        return leadStatus;
    }

    public String getSource() {
        return source;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public Integer getContacts() {
        return contacts;
    }

    public OffsetDateTime getLastContactAt() {
        return lastContactAt;
    }

    public OffsetDateTime getNextFollowupAt() {
        return nextFollowupAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public Integer getCompleteness() {
        return completeness;
    }

    public Long getVersion() {
        return version;
    }

    public Boolean getArchived() {
        return archived;
    }

    public OffsetDateTime getArchivedAt() {
        return archivedAt;
    }

    public String getArchivedBy() {
        return archivedBy;
    }

    public String getMergedInto() {
        return mergedInto;
    }

    public String getArchiveReason() {
        return archiveReason;
    }

    public Integer getOpenFollowups() {
        return openFollowups;
    }

    public String getEmail() {
        return email;
    }
}
