package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.domain.ContactEnums;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code ContactRow}（契约 required 全 22 字段，未知为 null）。
 *
 * <p>全局 {@code default-property-inclusion: non_null} 会丢掉 null 字段，而契约要求
 * 「所有字段恒出现」，所以这里显式 {@link JsonInclude.Include#ALWAYS}。
 *
 * <p>形状差异对齐契约：{@code id}/{@code companyId} 为字符串（D-M1-05），
 * {@code crossCompanyEmail} 为字符串数组，{@code contactability} 由后端计算（只读）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactRowDto {

    private String id;
    private String companyId;
    private String companyName;
    private Boolean companyArchived;
    private String firstName;
    private String lastName;
    private String fullName;
    private String jobTitle;
    private String department;
    private String email;
    private String emailStatus;
    private String phone;
    private String linkedinUrl;
    private String country;
    private String source;
    private String sourceLabel;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private Boolean archived;
    private Long version;
    private String contactability;
    private List<String> crossCompanyEmail;

    public ContactRowDto() {
    }

    /**
     * 实体 → 契约行。
     *
     * @param contact 已带派生列（companyName/companyArchived/companyLeadStatus）的实体
     */
    public static ContactRowDto from(Contact contact) {
        ContactRowDto dto = new ContactRowDto();
        dto.id = contact.getId() == null ? null : String.valueOf(contact.getId());
        dto.companyId = contact.getCompanyId() == null ? null : String.valueOf(contact.getCompanyId());
        dto.companyName = contact.getCompanyName();
        dto.companyArchived = contact.getCompanyArchived() == null ? Boolean.FALSE : contact.getCompanyArchived();
        dto.firstName = contact.getFirstName();
        dto.lastName = contact.getLastName();
        dto.fullName = contact.getFullName();
        dto.jobTitle = contact.getJobTitle();
        dto.department = contact.getDepartment();
        dto.email = contact.getEmail();
        dto.emailStatus = contact.getEmailStatus();
        dto.phone = contact.getPhone();
        dto.linkedinUrl = contact.getLinkedinUrl();
        dto.country = contact.getCountry();
        dto.source = contact.getSource();
        dto.sourceLabel = ContactEnums.ContactSource.labelOf(contact.getSource());
        dto.createdAt = contact.getCreatedAt();
        dto.updatedAt = contact.getUpdatedAt();
        dto.archived = contact.getArchivedAt() != null;
        dto.version = contact.getVersion();
        dto.contactability = ContactEnums.Contactability.of(
                contact.getArchivedAt() != null,
                contact.getCompanyLeadStatus(),
                contact.getEmail(),
                contact.getEmailStatus()).name();
        dto.crossCompanyEmail = splitCrossCompany(contact.getCrossCompanyEmail());
        return dto;
    }

    /** 逗号分隔的公司 ID 串 → 去重字符串列表；null/空白为 {@code []}。 */
    private static List<String> splitCrossCompany(String aggregated) {
        if (aggregated == null || aggregated.isBlank()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (String part : aggregated.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !ids.contains(trimmed)) {
                ids.add(trimmed);
            }
        }
        ids.sort(String::compareTo);
        return ids;
    }

    public String getId() {
        return id;
    }

    public String getCompanyId() {
        return companyId;
    }

    public String getCompanyName() {
        return companyName;
    }

    public Boolean getCompanyArchived() {
        return companyArchived;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getFullName() {
        return fullName;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public String getDepartment() {
        return department;
    }

    public String getEmail() {
        return email;
    }

    public String getEmailStatus() {
        return emailStatus;
    }

    public String getPhone() {
        return phone;
    }

    public String getLinkedinUrl() {
        return linkedinUrl;
    }

    public String getCountry() {
        return country;
    }

    public String getSource() {
        return source;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public Boolean getArchived() {
        return archived;
    }

    public Long getVersion() {
        return version;
    }

    public String getContactability() {
        return contactability;
    }

    public List<String> getCrossCompanyEmail() {
        return crossCompanyEmail;
    }
}
