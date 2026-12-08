package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.crm.domain.ContactEnums;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ErrorDetails;

/**
 * {@code ContactPayload}：新建联系人请求体。
 *
 * <p>必填（契约 required）：{@code companyId}、{@code source}；姓名允许
 * {@code fullName} 或 {@code firstName}/{@code lastName}，两者皆空返回 422（fieldErrors.fullName）。
 *
 * <p>校验分两层：必填/长度走注解，格式（邮箱、LinkedIn）与枚举值由服务层翻译成 422 字段错误，
 * 保证错误体里带 {@code field}/{@code errorKey} 而不是一句笼统消息。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactCreatePayload {

    @jakarta.validation.constraints.NotBlank(message = "companyId is required")
    private String companyId;

    @jakarta.validation.constraints.Size(max = 255)
    private String fullName;

    @jakarta.validation.constraints.Size(max = 128)
    private String firstName;

    @jakarta.validation.constraints.Size(max = 128)
    private String lastName;

    @jakarta.validation.constraints.Size(max = 255)
    private String jobTitle;

    @jakarta.validation.constraints.Size(max = 128)
    private String department;

    @jakarta.validation.constraints.Size(max = 320)
    private String email;

    @jakarta.validation.constraints.Size(max = 64)
    private String phone;

    @jakarta.validation.constraints.Size(max = 512)
    private String linkedinUrl;

    @jakarta.validation.constraints.Size(max = 128)
    private String country;

    @jakarta.validation.constraints.NotBlank(message = "source is required")
    private String source;

    @jakarta.validation.constraints.Size(max = 512)
    private String sourceUrl;

    private String emailStatus;

    public String getCompanyId() {
        return companyId;
    }

    public void setCompanyId(String companyId) {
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

    public String getEmailStatus() {
        return emailStatus;
    }

    public void setEmailStatus(String emailStatus) {
        this.emailStatus = emailStatus;
    }

    /** 校验枚举值（source / emailStatus），非法值 422 字段错误。 */
    public void requireValidEnums() {
        if (source != null && !ContactEnums.ContactSource.names().contains(source)) {
            throw invalidEnum("source", ContactEnums.ContactSource.names());
        }
        if (emailStatus != null && !ContactEnums.EmailVerificationStatus.names().contains(emailStatus)) {
            throw invalidEnum("emailStatus", ContactEnums.EmailVerificationStatus.names());
        }
    }

    /** 422 字段错误：{@code <field> must be one of ...}。 */
    public static BusinessException invalidEnum(String field, java.util.Set<String> allowed) {
        String message = field + " must be one of " + String.join(", ", new java.util.TreeSet<>(allowed));
        return BusinessException.validation(
                ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                        .fieldError(field, "INVALID_VALUE", message)
                        .build(),
                message);
    }
}
