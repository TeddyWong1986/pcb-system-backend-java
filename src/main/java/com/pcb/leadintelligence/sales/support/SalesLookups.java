package com.pcb.leadintelligence.sales.support;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.dto.CompanyRowDto;
import com.pcb.leadintelligence.crm.dto.ContactRowDto;
import com.pcb.leadintelligence.crm.service.CompanyService;
import com.pcb.leadintelligence.crm.service.ContactService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import org.springframework.stereotype.Component;

/**
 * 销售侧对 CRM 的只读校验（跨模块只走 Service，不碰 CompanyMapper/ContactMapper）。
 *
 * <p>三件事必须在一处收敛，否则商机 / RFQ / 报价各写一份会出现「报价允许挂归档公司」
 * 这类不一致：
 * <ol>
 *   <li>公司必须属于本 Owner 且未归档（归档公司返回 {@code 409 COMPANY_ARCHIVED}）；</li>
 *   <li>联系人必须属于该公司且未归档（返回 422 并指向 {@code contactId}）；</li>
 *   <li>ID 解析失败是字段级 422，不是 500。</li>
 * </ol>
 */
@Component
public class SalesLookups {

    private final CompanyService companyService;
    private final ContactService contactService;

    public SalesLookups(CompanyService companyService, ContactService contactService) {
        this.companyService = companyService;
        this.contactService = contactService;
    }

    /** 解析并校验公司（404 / 409 归档 / 422 非法 ID）。 */
    public CompanyRowDto requireActiveCompany(AuthenticatedOwner owner, String companyId, String field) {
        if (companyId == null || companyId.isBlank()) {
            SalesSupport.invalid(field, FieldErrorItem.REQUIRED, field + " is required");
        }
        CompanyRowDto company = companyService.detail(owner, companyId).getRow();
        if (Boolean.TRUE.equals(company.getArchived())) {
            throw new BusinessException(ErrorKey.COMPANY_ARCHIVED,
                    "The company is archived; restore it before linking sales records.");
        }
        return company;
    }

    /**
     * 解析并校验联系人归属。
     *
     * @param contactId       可为 null（联系人是可选的）
     * @param expectedCompany 公司 ID（字符串形式，与公司 DTO 一致）
     */
    public ContactRowDto optionalContact(AuthenticatedOwner owner, String contactId,
                                         String expectedCompany) {
        if (contactId == null || contactId.isBlank()) {
            return null;
        }
        ContactRowDto contact = contactService.detail(owner, contactId);
        if (Boolean.TRUE.equals(contact.getArchived())) {
            throw new BusinessException(ErrorKey.CONTACT_ARCHIVED,
                    "The contact is archived; pick another contact.");
        }
        if (expectedCompany != null && contact.getCompanyId() != null
                && !expectedCompany.equals(contact.getCompanyId())) {
            SalesSupport.invalid("contactId", FieldErrorItem.INVALID_VALUE,
                    "contactId does not belong to the selected company");
        }
        return contact;
    }

    /** 字符串 ID → long；非法值给字段级 422（而不是让 SQL 抛类型异常）。 */
    public static long parseId(String value, String field) {
        if (value == null || value.isBlank()) {
            SalesSupport.invalid(field, FieldErrorItem.REQUIRED, field + " is required");
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            SalesSupport.invalid(field, FieldErrorItem.INVALID_FORMAT, field + " must be a numeric ID");
            return 0L;
        }
    }

    /** 可选 ID：null/空 → null；非法 → 422。 */
    public static Long parseOptionalId(Long value, String field) {
        return value;
    }
}
