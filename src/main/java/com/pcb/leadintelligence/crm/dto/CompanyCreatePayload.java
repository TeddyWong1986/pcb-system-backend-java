package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.crm.domain.LeadEnums;

import java.math.BigDecimal;
import java.util.Set;

/**
 * {@code CompanyCreatePayload}：新建公司请求体。
 *
 * <p>必填（契约 required）：{@code companyName}、{@code website}、{@code countryCode}、{@code sourceNote}。
 * 事实必须有出处（sourceNote，DATA-SOURCE §10）。
 *
 * <p>校验分两层：必填/长度/格式走 {@link jakarta.validation} 注解，非法枚举值（source、
 * revenueCurrency）由服务层翻译成 422 字段错误——枚举不在 Bean Validation 注解里能表达，
 * 与其在契约里再引一份 schema，不如在这里显式校验。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyCreatePayload {

    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Size(max = 200)
    private String companyName;

    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Size(max = 255)
    private String website;

    @jakarta.validation.constraints.Pattern(regexp = "^[A-Z]{2}$")
    private String countryCode;

    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Size(max = 500)
    private String sourceNote;

    private String legalName;
    private String region;
    private String city;
    private String address;
    private String industry;
    private String companyType;
    private String employeeSize;
    private String annualRevenue;
    private String revenueCurrency;
    private String revenuePeriod;
    private String products;
    private String description;
    private Boolean pcbRelated;
    private String email;
    private String source;
    private String sourceUrl;

    /** 允许出现的 source 值（非法值报 422，避免数据库 CHECK 兜底成 500）。 */
    private static final Set<String> SOURCES = Set.of(
            "GOOGLE", "CUSTOMS", "LINKEDIN", "WEBSITE", "B2B", "EXHIBITION", "CSV_IMPORT", "MANUAL");

    private static final Set<String> CURRENCIES = Set.of(
            "USD", "EUR", "GBP", "CNY", "JPY");

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }

    public String getWebsite() {
        return website;
    }

    public void setWebsite(String website) {
        this.website = website;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getSourceNote() {
        return sourceNote;
    }

    public void setSourceNote(String sourceNote) {
        this.sourceNote = sourceNote;
    }

    public String getLegalName() {
        return legalName;
    }

    public void setLegalName(String legalName) {
        this.legalName = legalName;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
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

    public String getAnnualRevenue() {
        return annualRevenue;
    }

    public void setAnnualRevenue(String annualRevenue) {
        this.annualRevenue = annualRevenue;
    }

    public String getRevenueCurrency() {
        return revenueCurrency;
    }

    public void setRevenueCurrency(String revenueCurrency) {
        this.revenueCurrency = revenueCurrency;
    }

    public String getRevenuePeriod() {
        return revenuePeriod;
    }

    public void setRevenuePeriod(String revenuePeriod) {
        this.revenuePeriod = revenuePeriod;
    }

    public String getProducts() {
        return products;
    }

    public void setProducts(String products) {
        this.products = products;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Boolean getPcbRelated() {
        return pcbRelated;
    }

    public void setPcbRelated(Boolean pcbRelated) {
        this.pcbRelated = pcbRelated;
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

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    /** 校验枚举字段（source / revenueCurrency），非法值抛 422 字段级业务异常。 */
    public void requireValidEnums() {
        if (source != null && !SOURCES.contains(source)) {
            throw invalidEnum("source", "source must be one of " + SOURCES);
        }
        if (revenueCurrency != null && !CURRENCIES.contains(revenueCurrency)) {
            throw invalidEnum("revenueCurrency", "revenueCurrency must be one of " + CURRENCIES);
        }
    }

    private static com.pcb.leadintelligence.platform.error.BusinessException invalidEnum(String field, String message) {
        com.pcb.leadintelligence.platform.web.ErrorDetails details =
                com.pcb.leadintelligence.platform.web.ErrorDetails.builder(
                        com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED.name())
                        .fieldError(field, "INVALID_VALUE", message)
                        .build();
        return new com.pcb.leadintelligence.platform.error.BusinessException(
                com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED, message, details);
    }
}
