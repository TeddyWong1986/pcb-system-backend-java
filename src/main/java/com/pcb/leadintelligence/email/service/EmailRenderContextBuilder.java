package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 邮件渲染上下文（模板变量 → 取值）。
 *
 * <p>变量命名以原型/前端契约（front-vue mock seed 的 VARS）为准，全部为下划线扁平键：
 * {@code company_name}、{@code contact_name}、{@code product_name}、{@code sender_name}、
 * {@code company_website}。同时保留 {@code company.name}/{@code contact.name} 点路径别名，
 * 便于模板使用嵌套写法。
 *
 * <p>取值一律来自库内真实数据（Company/Contact/EmailAccount），不再使用占位串，
 * 保证「预览看到的正文 == 审批快照 == 实际发信正文」。
 */
@Component
public class EmailRenderContextBuilder {

    private final CompanyMapper companyMapper;
    private final ContactMapper contactMapper;
    private final EmailAccountMapper accountMapper;

    public EmailRenderContextBuilder(CompanyMapper companyMapper,
                                     ContactMapper contactMapper,
                                     EmailAccountMapper accountMapper) {
        this.companyMapper = companyMapper;
        this.contactMapper = contactMapper;
        this.accountMapper = accountMapper;
    }

    /**
     * 组装渲染上下文。
     *
     * @param ownerId   Owner 隔离
     * @param companyId 目标企业（可空）
     * @param contactId 目标联系人（可空）
     * @param accountId 发件账号（用于 sender_name，可空）
     * @param productName 产品名（可空，缺省用企业 products 字段）
     */
    public Map<String, Object> build(long ownerId, Long companyId, Long contactId,
                                     Long accountId, String productName) {
        Map<String, Object> context = new LinkedHashMap<>();
        Company company = companyId == null ? null : companyMapper.findById(ownerId, companyId);
        if (companyId != null) {
            context.put("companyId", companyId);
            context.put("company_name", company == null ? "" : nullToEmpty(company.getCompanyName()));
            context.put("companyName", company == null ? "" : nullToEmpty(company.getCompanyName()));
            context.put("company_website", company == null ? "" : nullToEmpty(company.getWebsite()));
            context.put("companyWebsite", company == null ? "" : nullToEmpty(company.getWebsite()));
            context.put("company.name", company == null ? "" : nullToEmpty(company.getCompanyName()));
            if (productName == null || productName.isBlank()) {
                productName = company == null ? null : company.getProducts();
            }
        }
        Contact contact = contactId == null ? null : contactMapper.findById(ownerId, contactId);
        if (contactId != null) {
            context.put("contactId", contactId);
            context.put("contact_name", contact == null ? "" : nullToEmpty(contact.getFullName()));
            context.put("contactName", contact == null ? "" : nullToEmpty(contact.getFullName()));
            context.put("contact.name", contact == null ? "" : nullToEmpty(contact.getFullName()));
        }
        EmailAccount account = accountId == null ? null : accountMapper.findById(ownerId, accountId);
        String senderName = account == null ? "" : nullToEmpty(account.getSenderName());
        if (senderName.isBlank() && account != null) {
            senderName = nullToEmpty(account.getAccountName());
        }
        context.put("sender_name", senderName);
        String product = productName == null ? "" : productName;
        context.put("product_name", product);
        context.put("productName", product);
        return context;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
