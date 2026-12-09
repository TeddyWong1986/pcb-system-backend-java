package com.pcb.leadintelligence.platform.persistence;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 公司写入的用例入口（J03 事务边界演示，J04 起复用）。
 *
 * <p>两个入口分别对应两类并发语义：
 * <ul>
 *   <li>{@link #createIdempotent}：幂等创建——同键同体重放返回同一公司 ID，同键异体 409；</li>
 *   <li>{@link #updateWithVersion}：乐观并发更新——基于 version 的条件更新，
 *       并发编辑只有一个成功，另一个 {@code STALE_VERSION}（409）。</li>
 * </ul>
 */
@Service
public class CompanyWriteService {

    private static final String OPERATION_CREATE = "company.create";

    private final IdempotentWriter writer;
    private final CompanyMapper companies;

    public CompanyWriteService(IdempotentWriter writer, CompanyMapper companies) {
        this.writer = writer;
        this.companies = companies;
    }

    /**
     * 幂等创建公司：同键同体重放返回首次执行结果（同一公司 ID），同键异体抛
     * {@code IDEMPOTENCY_CONFLICT}，失败不留半写。
     */
    public Long createIdempotent(Long ownerId, String idempotencyKey, String method, String path,
                                 String normalizedBody, Supplier<Company> newCompany) {
        return writer.execute(new IdempotencyKey(ownerId, OPERATION_CREATE, idempotencyKey),
                method, path, normalizedBody, Long.class, () -> {
                    Company company = newCompany.get();
                    company.setOwnerId(ownerId);
                    company.setVersion(0L);
                    company.setState("active");
                    companies.insert(company);
                    return company.getId();
                });
    }

    /**
     * 基于版本的并发更新：{@code WHERE id=? AND owner_id=? AND version=?} 条件更新。
     *
     * @throws BusinessException {@code NOT_FOUND}（不存在或跨 Owner）/ {@code STALE_VERSION}（版本过期）
     */
    public void updateWithVersion(Long ownerId, Long id, Long expectedVersion, Consumer<Company> mutate) {
        Company existing = companies.selectOne(new LambdaQueryWrapper<Company>()
                .eq(Company::getId, id)
                .eq(Company::getOwnerId, ownerId));
        if (existing == null) {
            throw BusinessException.notFound("Company not found");
        }
        Company patch = copyOf(existing);
        mutate.accept(patch);

        int affected = companies.update(null, new LambdaUpdateWrapper<Company>()
                .eq(Company::getId, id)
                .eq(Company::getOwnerId, ownerId)
                .eq(Company::getVersion, expectedVersion)
                .set(Company::getCompanyName, patch.getCompanyName())
                .set(Company::getNormalizedName, patch.getNormalizedName())
                .set(Company::getLegalName, patch.getLegalName())
                .set(Company::getWebsite, patch.getWebsite())
                .set(Company::getDomain, patch.getDomain())
                .set(Company::getCountryCode, patch.getCountryCode())
                .set(Company::getCountryName, patch.getCountryName())
                .set(Company::getCity, patch.getCity())
                .set(Company::getAddress, patch.getAddress())
                .set(Company::getIndustry, patch.getIndustry())
                .set(Company::getCompanyType, patch.getCompanyType())
                .set(Company::getEmployeeSize, patch.getEmployeeSize())
                .set(Company::getAnnualRevenue, patch.getAnnualRevenue())
                .set(Company::getCurrency, patch.getCurrency())
                .set(Company::getDescription, patch.getDescription())
                .set(Company::getPcbRelated, patch.getPcbRelated())
                .set(Company::getLeadScore, patch.getLeadScore())
                .set(Company::getLeadGrade, patch.getLeadGrade())
                .set(Company::getLeadStatus, patch.getLeadStatus())
                .set(Company::getState, patch.getState())
                .set(Company::getVersion, existing.getVersion() + 1)
                .set(Company::getUpdatedAt, OffsetDateTime.now()));

        if (affected == 0) {
            // 条件更新未命中：行已不存在（跨 Owner 按 NOT_FOUND）或版本已被并发更新。
            Company current = companies.selectOne(new LambdaQueryWrapper<Company>()
                    .eq(Company::getId, id)
                    .eq(Company::getOwnerId, ownerId));
            if (current == null) {
                throw BusinessException.notFound("Company not found");
            }
            throw new BusinessException(ErrorKey.STALE_VERSION,
                    "Company was modified by another request; re-read and retry");
        }
    }

    private Company copyOf(Company source) {
        // products 为普通文本列（逗号分隔），由 company_sources 等关联维护，不在本入口更新。
        Company copy = new Company();
        copy.setId(source.getId());
        copy.setOwnerId(source.getOwnerId());
        copy.setCompanyName(source.getCompanyName());
        copy.setNormalizedName(source.getNormalizedName());
        copy.setLegalName(source.getLegalName());
        copy.setWebsite(source.getWebsite());
        copy.setDomain(source.getDomain());
        copy.setCountryCode(source.getCountryCode());
        copy.setCountryName(source.getCountryName());
        copy.setCity(source.getCity());
        copy.setAddress(source.getAddress());
        copy.setIndustry(source.getIndustry());
        copy.setCompanyType(source.getCompanyType());
        copy.setEmployeeSize(source.getEmployeeSize());
        copy.setAnnualRevenue(source.getAnnualRevenue());
        copy.setCurrency(source.getCurrency());
        copy.setDescription(source.getDescription());
        copy.setProducts(source.getProducts());
        copy.setPcbRelated(source.getPcbRelated());
        copy.setLeadScore(source.getLeadScore());
        copy.setLeadGrade(source.getLeadGrade());
        copy.setLeadStatus(source.getLeadStatus());
        copy.setState(source.getState());
        return copy;
    }
}
