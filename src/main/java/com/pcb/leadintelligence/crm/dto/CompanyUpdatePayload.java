package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.crm.domain.LeadEnums;

import java.util.Set;

/**
 * {@code CompanyUpdatePayload}：更新公司请求体（契约 CompanyUpdatePayload）。
 *
 * <p>结构：{@code version} 必填（乐观锁）；{@code fields} 为允许更新的字段子集
 * （camelCase，只提交要改的键，未提交者不改）；{@code leadStatus} 与 {@code reason}
 * 在顶层。{@code fields} 或 {@code leadStatus} 至少传一个，否则 422。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyUpdatePayload {

    private Long version;

    /** 允许更新的字段子集（契约 fields 对象）。 */
    private CompanyUpdateFields fields;

    private String leadStatus;
    private String reason;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public CompanyUpdateFields getFields() {
        return fields;
    }

    public void setFields(CompanyUpdateFields fields) {
        this.fields = fields;
    }

    public String getLeadStatus() {
        return leadStatus;
    }

    public void setLeadStatus(String leadStatus) {
        this.leadStatus = leadStatus;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    // ---- fields 委托（服务层按白名单读取） ----

    public String getCompanyName() {
        return fields == null ? null : fields.getCompanyName();
    }

    public String getLegalName() {
        return fields == null ? null : fields.getLegalName();
    }

    public String getWebsite() {
        return fields == null ? null : fields.getWebsite();
    }

    public String getCountryCode() {
        return fields == null ? null : fields.getCountryCode();
    }

    public String getCountryName() {
        return fields == null ? null : fields.getCountryName();
    }

    public String getRegion() {
        return fields == null ? null : fields.getRegion();
    }

    public String getCity() {
        return fields == null ? null : fields.getCity();
    }

    public String getAddress() {
        return fields == null ? null : fields.getAddress();
    }

    public String getIndustry() {
        return fields == null ? null : fields.getIndustry();
    }

    public String getCompanyType() {
        return fields == null ? null : fields.getCompanyType();
    }

    public String getEmployeeSize() {
        return fields == null ? null : fields.getEmployeeSize();
    }

    public String getAnnualRevenue() {
        return fields == null ? null : fields.getAnnualRevenue();
    }

    public String getRevenueCurrency() {
        return fields == null ? null : fields.getRevenueCurrency();
    }

    public String getRevenuePeriod() {
        return fields == null ? null : fields.getRevenuePeriod();
    }

    public String getRevenueSource() {
        return fields == null ? null : fields.getRevenueSource();
    }

    public String getProducts() {
        return fields == null ? null : fields.getProducts();
    }

    public String getDescription() {
        return fields == null ? null : fields.getDescription();
    }

    public Boolean getPcbRelated() {
        return fields == null ? null : fields.getPcbRelated();
    }

    public Integer getLeadScore() {
        return fields == null ? null : fields.getLeadScore();
    }

    public String getLeadGrade() {
        return fields == null ? null : fields.getLeadGrade();
    }

    public String getSource() {
        return fields == null ? null : fields.getSource();
    }

    public String getSourceLabel() {
        return fields == null ? null : fields.getSourceLabel();
    }

    public String getEmail() {
        return fields == null ? null : fields.getEmail();
    }

    /**
     * 校验枚举值（leadStatus / source / revenueCurrency），非法值抛
     * {@code BusinessException(VALIDATION_FAILED, fieldErrors=[{field, errorKey: INVALID_VALUE}])}。
     */
    public void requireValidEnums() {
        if (leadStatus != null && !LeadEnums.LEAD_STATUSES.contains(leadStatus)) {
            throw invalidEnum("leadStatus", LeadEnums.LEAD_STATUSES);
        }
        if (getSource() != null && !LeadEnums.SOURCES.contains(getSource())) {
            throw invalidEnum("source", LeadEnums.SOURCES);
        }
        if (getRevenueCurrency() != null && !LeadEnums.CURRENCIES.contains(getRevenueCurrency())) {
            throw invalidEnum("revenueCurrency", LeadEnums.CURRENCIES);
        }
    }

    private static com.pcb.leadintelligence.platform.error.BusinessException invalidEnum(String field, Set<String> allowed) {
        String message = field + " must be one of " + allowed;
        com.pcb.leadintelligence.platform.web.ErrorDetails details =
                com.pcb.leadintelligence.platform.web.ErrorDetails.builder(
                        com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED.name())
                        .fieldError(field, "INVALID_VALUE", message)
                        .build();
        return new com.pcb.leadintelligence.platform.error.BusinessException(
                com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED, message, details);
    }
}
