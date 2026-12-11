package com.pcb.leadintelligence.crm.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.domain.AuditEvent;
import com.pcb.leadintelligence.crm.domain.CompanySource;
import com.pcb.leadintelligence.crm.domain.LeadEnums;
import com.pcb.leadintelligence.crm.dto.CompanyArchivePayload;
import com.pcb.leadintelligence.crm.dto.CompanyArchiveResultDto;
import com.pcb.leadintelligence.crm.dto.CompanyCreatePayload;
import com.pcb.leadintelligence.crm.dto.CompanyDetailDto;
import com.pcb.leadintelligence.crm.dto.CompanyListQuery;
import com.pcb.leadintelligence.crm.dto.CompanyRowChangeDto;
import com.pcb.leadintelligence.crm.dto.CompanyRowDto;
import com.pcb.leadintelligence.crm.dto.CompanySourceRowDto;
import com.pcb.leadintelligence.crm.dto.CompanySourcesDto;
import com.pcb.leadintelligence.crm.dto.CompanyStageDto;
import com.pcb.leadintelligence.crm.dto.CompanyStatsDto;
import com.pcb.leadintelligence.crm.dto.CompanyTimelineCategoryDto;
import com.pcb.leadintelligence.crm.dto.CompanyTimelineDto;
import com.pcb.leadintelligence.crm.dto.CompanyTimelineEventDto;
import com.pcb.leadintelligence.crm.dto.CompanyUpdatePayload;
import com.pcb.leadintelligence.crm.dto.CompanyUpdateResultDto;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.PageResult;
import com.pcb.leadintelligence.platform.web.SortWhitelist;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Company read/write service (task J06, API-05.01–05.03).
 *
 * <p>查询预算：列表一次请求最多 3 条业务 SELECT（分页行 + 统计聚合 + 归档计数），与行数无关，
 * 联系人聚合以内联子查询按页计算，不按行发查询。写入走乐观并发（{@code version} 条件更新），
 * 归档/恢复只对匹配状态生效，否则 409 STATE_CONFLICT（契约 TBD-08）。</p>
 */
@Service
public class CompanyService {

    private static final Logger log = LoggerFactory.getLogger(CompanyService.class);
    private static final Set<String> SORT_FIELDS =
            Set.of("companyName", "leadScore", "leadGrade", "leadStatus", "city", "country", "industry", "contacts");
    private static final SortWhitelist SORT_WHITELIST =
            SortWhitelist.of("companyName", SORT_FIELDS.toArray(new String[0]));

    private final CompanyMapper companyMapper;
    private final AuditEventMapper auditEventMapper;
    private final CompanySourceMapper companySourceMapper;
    private final ObjectMapper objectMapper;
    private final com.pcb.leadintelligence.followup.service.FollowupService followupService;

    public CompanyService(CompanyMapper companyMapper, AuditEventMapper auditEventMapper,
                          CompanySourceMapper companySourceMapper, ObjectMapper objectMapper,
                          com.pcb.leadintelligence.followup.service.FollowupService followupService) {
        this.companyMapper = companyMapper;
        this.auditEventMapper = auditEventMapper;
        this.companySourceMapper = companySourceMapper;
        this.objectMapper = objectMapper;
        this.followupService = followupService;
    }

    // ------------------------------------------------------------------ read

    /** 列表：分页行 + 统计聚合 + 归档计数，共 3 条业务 SELECT，与行数无关。 */
    @Transactional(readOnly = true)
    public PageResult<CompanyRowDto> list(AuthenticatedOwner owner, CompanyListQuery query) {
        if (query.getCountry() != null && !query.getCountry().matches("^[A-Z]{2}$")) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("country", "INVALID_VALUE", "country must be a two-letter uppercase code").build(),
                    "country must be a two-letter uppercase code");
        }
        SortWhitelist.Sort sort = SORT_WHITELIST.parse(query.getSort());
        PageRequest page = PageRequest.of(query.getPage(), query.getSize(), sort);
        String state = stateFilter(query.getArchived());
        String orderBy = orderBy(sort);
        List<Company> rows = companyMapper.pageRows(owner.requireOwnerId(), state, query.getKeyword(),
                query.getCountry(), query.getIndustry(), query.getCompanyType(), query.getGrade(),
                query.getStatus(), query.getSource(), null, orderBy, page.size(), (int) page.offset());
        CompanyMapper.CompanyGradeAggregate aggregate =
                companyMapper.aggregateStats(owner.requireOwnerId(), state, query.getKeyword(),
                        query.getCountry(), query.getIndustry(), query.getCompanyType(), query.getGrade(),
                        query.getStatus(), query.getSource());
        CompanyStatsDto statsDto = toStatsDto(aggregate, companyMapper.countArchived(owner.requireOwnerId()));
        List<CompanyRowDto> records = rows.stream().map(this::toRowDto).toList();
        return PageResult.withStats(records, statsDto.getTotal(), page, statsDto);
    }

    @Transactional(readOnly = true)
    public CompanyDetailDto detail(AuthenticatedOwner owner, String companyId) {
        Company company = requireCompany(owner, companyId);
        return new CompanyDetailDto(toRowDto(company),
                new CompanyStageDto(LeadEnums.stageReached(company.getLeadStatus()), LeadEnums.offPath(company.getLeadStatus())));
    }

    @Transactional(readOnly = true)
    public CompanySourcesDto sources(AuthenticatedOwner owner, String companyId) {
        requireCompany(owner, companyId);
        List<CompanySource> rows = companySourceMapper.findByCompany(owner.requireOwnerId(), requireId(companyId));
        List<CompanySourceRowDto> records = rows.stream().map(this::toSourceRowDto).toList();
        return new CompanySourcesDto(records);
    }

    @Transactional(readOnly = true)
    public CompanyTimelineDto timeline(AuthenticatedOwner owner, String companyId) {
        Company company = requireCompany(owner, companyId);
        long companyIdValue = requireId(companyId);
        List<AuditEvent> events = auditEventMapper.findForEntity(owner.requireOwnerId(), "company", companyIdValue);
        List<CompanySource> sources = companySourceMapper.findByCompany(owner.requireOwnerId(), companyIdValue);
        List<CompanyTimelineEventDto> records = new ArrayList<>();
        events.stream().map(this::toTimelineEventDto).forEach(records::add);
        sources.stream().map(source -> toSourceTimelineEvent(source, company)).forEach(records::add);
        records.sort(Comparator.comparing(CompanyTimelineEventDto::getAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        Map<String, Long> counts = new LinkedHashMap<>();
        for (CompanyTimelineEventDto record : records) {
            counts.merge(record.getCategory(), 1L, Long::sum);
        }
        List<CompanyTimelineCategoryDto> categories = counts.entrySet().stream()
                .map(entry -> new CompanyTimelineCategoryDto(entry.getKey(), entry.getKey(), entry.getValue()))
                .toList();
        return new CompanyTimelineDto(records, categories,
                new CompanyStageDto(LeadEnums.stageReached(company.getLeadStatus()),
                        LeadEnums.offPath(company.getLeadStatus())));
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public CompanyRowDto create(AuthenticatedOwner owner, CompanyCreatePayload payload) {
        payload.requireValidEnums();
        String domain = normalizeDomain(payload.getWebsite());
        Long holderId = companyMapper.findDomainHolder(owner.requireOwnerId(), domain, null);
        if (holderId != null) {
            throw new BusinessException(ErrorKey.DUPLICATE_DOMAIN, "Domain is already used by another company",
                    ErrorDetails.builder("DUPLICATE_DOMAIN").put("companyId", holderId).build());
        }
        Company company = new Company();
        company.setOwnerId(owner.requireOwnerId());
        company.setCompanyName(payload.getCompanyName().trim());
        company.setNormalizedName(payload.getCompanyName().trim().toLowerCase());
        company.setLegalName(payload.getLegalName());
        company.setWebsite(payload.getWebsite());
        company.setDomain(domain);
        company.setCountryCode(payload.getCountryCode());
        company.setRegion(payload.getRegion());
        company.setCity(payload.getCity());
        company.setAddress(payload.getAddress());
        company.setIndustry(payload.getIndustry());
        company.setCompanyType(payload.getCompanyType());
        company.setEmployeeSize(payload.getEmployeeSize());
        company.setAnnualRevenue(parseRevenue(payload.getAnnualRevenue()));
        company.setCurrency(payload.getRevenueCurrency() == null ? "USD" : payload.getRevenueCurrency());
        company.setDescription(payload.getDescription());
        company.setProducts(payload.getProducts());
        company.setPcbRelated(payload.getPcbRelated());
        company.setLeadScore(0);
        company.setLeadGrade(null);
        company.setLeadStatus("NEW");
        company.setSource(payload.getSource() == null ? "MANUAL" : payload.getSource());
        company.setSourceLabel(payload.getSourceNote());
        company.setRevenuePeriod(payload.getRevenuePeriod());
        company.setEmail(payload.getEmail());
        company.setVersion(1L);
        company.setState("active");
        try {
            companyMapper.insert(company);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            // 并发下唯一约束兜底：翻译成 409 DUPLICATE_DOMAIN（details.companyId 指向占用者）。
            Long holder = companyMapper.findDomainHolder(owner.requireOwnerId(), domain, null);
            throw new BusinessException(ErrorKey.DUPLICATE_DOMAIN, "Domain is already used by another company",
                    ErrorDetails.builder("DUPLICATE_DOMAIN")
                            .put("companyId", holder == null ? company.getId() : holder)
                            .build());
        }
        audit(owner, company.getId(), "company.created", null, company);
        writeSourceRecord(owner, company, payload.getSourceNote());
        log.info("company created id={} owner={}", company.getId(), owner.requireOwnerId());
        return toRowDto(company);
    }

    // ------------------------------------------------------------------ update

    /** 归一化名称占用查询（原始记录导入的疑似重复检测：命中即 SENT_TO_REVIEW）。 */
    @Transactional(readOnly = true)
    public Long findNormalizedNameHolder(long ownerId, String companyName) {
        return companyMapper.findNormalizedNameHolder(ownerId, companyName.trim().toLowerCase());
    }

    /** 域名占用查询（原始记录导入的 LINKED_EXISTING 判定：命中即关联已有公司，不新建）。 */
    @Transactional(readOnly = true)
    public Long findDomainHolder(long ownerId, String website) {
        return companyMapper.findDomainHolder(ownerId, normalizeDomain(website), null);
    }

    /** 部分更新 + 乐观并发：缺 version 422 VERSION_REQUIRED；归档公司 409 COMPANY_ARCHIVED；版本不符 409 STALE_VERSION（details.currentVersion）。 */
    @Transactional
    public CompanyUpdateResultDto update(AuthenticatedOwner owner, String companyId, CompanyUpdatePayload payload) {
        if (payload.getVersion() == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("version", "VERSION_REQUIRED", "version is required").build(),
                    "version is required");
        }
        payload.requireValidEnums();
        Company company = requireCompany(owner, companyId);
        if ("archived".equals(company.getState())) {
            throw new BusinessException(ErrorKey.COMPANY_ARCHIVED, "Company is archived and cannot be edited");
        }
        Map<String, String> before = captureBefore(company);
        applyPatch(company, payload);
        String updates = buildUpdates(company);
        if (!updates.isEmpty()) {
            int affected = companyMapper.updateWithVersion(updates, company.getId(), owner.requireOwnerId(),
                    payload.getVersion());
            if (affected == 0) {
                Company current = companyMapper.findById(owner.requireOwnerId(), requireId(companyId));
                if (current != null && "archived".equals(current.getState())) {
                    throw new BusinessException(ErrorKey.COMPANY_ARCHIVED,
                            "Company is archived and cannot be edited");
                }
                throw new BusinessException(ErrorKey.STALE_VERSION, "Company version is stale",
                        ErrorDetails.builder("STALE_VERSION")
                                .put("currentVersion", current == null ? payload.getVersion() : current.getVersion())
                                .build());
            }
        }
        List<CompanyRowChangeDto> changes = changesOf(before, company);
        Company updated = companyMapper.findById(owner.requireOwnerId(), requireId(companyId));
        audit(owner, updated.getId(), "company.updated", before, updated);
        // J16 停止矩阵：公司进入 won / lost / do_not_contact 时停止其未终结跟进任务。
        if (!java.util.Objects.equals(before.get("leadStatus"), updated.getLeadStatus())) {
            followupService.applyStopMatrixByCompany(owner.requireOwnerId(), updated.getId(), "lead-status");
        }
        return new CompanyUpdateResultDto(new CompanyDetailDto(toRowDto(updated),
                new CompanyStageDto(LeadEnums.stageReached(updated.getLeadStatus()),
                        LeadEnums.offPath(updated.getLeadStatus()))), changes);
    }

    // ------------------------------------------------------------------ archive / restore

    /** 归档：仅 active；重复归档 409 STATE_CONFLICT。 */
    @Transactional
    public CompanyArchiveResultDto archive(AuthenticatedOwner owner, String companyId, CompanyArchivePayload payload) {
        requireCompany(owner, companyId);
        Long companyIdValue = requireId(companyId);
        int affected = companyMapper.archive(companyIdValue, owner.requireOwnerId(),
                payload == null ? null : payload.getReason(), String.valueOf(owner.requireUserId()));
        if (affected == 0) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Company is not active and cannot be archived");
        }
        Company archived = companyMapper.findById(owner.requireOwnerId(), requireId(companyId));
        audit(owner, archived.getId(), "company.archived", null, archived);
        // J16 停止矩阵：归档即停止该公司全部未终结跟进任务（COMPANY_ARCHIVED）。
        followupService.applyStopMatrixByCompany(owner.requireOwnerId(), archived.getId(), "archive");
        log.info("company archived id={} owner={}", companyId, owner.requireOwnerId());
        return new CompanyArchiveResultDto(companyId);
    }

    /** 恢复：仅 archived 且未合并；否则 409 STATE_CONFLICT（TBD-08）。 */
    @Transactional
    public CompanyDetailDto restore(AuthenticatedOwner owner, String companyId) {
        Company current = requireCompany(owner, companyId);
        if (!"archived".equals(current.getState())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Company is not archived and cannot be restored");
        }
        if (current.getMergedInto() != null) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Company was merged into another company and cannot be restored");
        }
        int affected = companyMapper.restore(current.getId(), owner.requireOwnerId());
        if (affected == 0) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Company cannot be restored");
        }
        Company restored = companyMapper.findById(owner.requireOwnerId(), requireId(companyId));
        audit(owner, restored.getId(), "company.restored", null, restored);
        log.info("company restored id={} owner={}", companyId, owner.requireOwnerId());
        return new CompanyDetailDto(toRowDto(restored),
                new CompanyStageDto(LeadEnums.stageReached(restored.getLeadStatus()),
                        LeadEnums.offPath(restored.getLeadStatus())));
    }

    // ------------------------------------------------------------------ helpers

    private Company requireCompany(AuthenticatedOwner owner, String companyId) {
        Company company = companyMapper.findById(owner.requireOwnerId(), requireId(companyId));
        if (company == null) {
            throw BusinessException.notFound("company");
        }
        return company;
    }

    /** 路径 id → Long；非数字按「不存在」处理（契约 PathIdParam 只约束字符集）。 */
    private Long requireId(String companyId) {
        if (companyId == null || companyId.isBlank()) {
            throw BusinessException.notFound("company");
        }
        try {
            return Long.valueOf(companyId.trim());
        } catch (NumberFormatException ex) {
            throw BusinessException.notFound("company");
        }
    }

    private String stateFilter(Boolean archived) {
        return Boolean.TRUE.equals(archived) ? "archived" : "active";
    }

    /** 白名单排序字段 → SQL 列；稳定排序兜底 c.id。 */
    private String orderBy(SortWhitelist.Sort sort) {
        String field = sort.field();
        String column = switch (field) {
            case "companyName" -> "c.company_name";
            case "leadScore" -> "c.lead_score";
            case "leadGrade" -> "c.lead_grade";
            case "leadStatus" -> "c.lead_status";
            case "city" -> "c.city";
            case "country" -> "c.country_code";
            case "industry" -> "c.industry";
            case "contacts" -> "contact_count";
            default -> "c.company_name";
        };
        return "ORDER BY " + column + " " + sort.sqlKeyword().toUpperCase(Locale.ROOT) + ", c.id ASC";
    }

    private void applyPatch(Company company, CompanyUpdatePayload payload) {
        if (payload.getCompanyName() != null) {
            company.setCompanyName(payload.getCompanyName().trim());
            company.setNormalizedName(payload.getCompanyName().trim().toLowerCase());
        }
        if (payload.getLegalName() != null) {
            company.setLegalName(payload.getLegalName());
        }
        if (payload.getWebsite() != null) {
            company.setWebsite(payload.getWebsite());
            company.setDomain(normalizeDomain(payload.getWebsite()));
        }
        if (payload.getCountryCode() != null) {
            company.setCountryCode(payload.getCountryCode());
        }
        if (payload.getRegion() != null) {
            company.setRegion(payload.getRegion());
        }
        if (payload.getCity() != null) {
            company.setCity(payload.getCity());
        }
        if (payload.getAddress() != null) {
            company.setAddress(payload.getAddress());
        }
        if (payload.getIndustry() != null) {
            company.setIndustry(payload.getIndustry());
        }
        if (payload.getCompanyType() != null) {
            company.setCompanyType(payload.getCompanyType());
        }
        if (payload.getEmployeeSize() != null) {
            company.setEmployeeSize(payload.getEmployeeSize());
        }
        if (payload.getAnnualRevenue() != null) {
            company.setAnnualRevenue(parseRevenue(payload.getAnnualRevenue()));
        }
        if (payload.getRevenueCurrency() != null) {
            company.setCurrency(payload.getRevenueCurrency());
        }
        if (payload.getRevenuePeriod() != null) {
            company.setRevenuePeriod(payload.getRevenuePeriod());
        }
        if (payload.getProducts() != null) {
            company.setProducts(payload.getProducts());
        }
        if (payload.getDescription() != null) {
            company.setDescription(payload.getDescription());
        }
        if (payload.getPcbRelated() != null) {
            company.setPcbRelated(payload.getPcbRelated());
        }
        if (payload.getEmail() != null) {
            company.setEmail(payload.getEmail());
        }
        if (payload.getSource() != null) {
            company.setSource(payload.getSource());
        }
        if (payload.getLeadStatus() != null) {
            company.setLeadStatus(payload.getLeadStatus());
        }
        if (payload.getLeadScore() != null) {
            company.setLeadScore(payload.getLeadScore());
        }
        if (payload.getLeadGrade() != null) {
            company.setLeadGrade(payload.getLeadGrade());
        }
        if (payload.getCountryName() != null) {
            company.setCountryName(payload.getCountryName());
        }
        if (payload.getRevenueSource() != null) {
            company.setRevenueSource(payload.getRevenueSource());
        }
        if (payload.getSourceLabel() != null) {
            company.setSourceLabel(payload.getSourceLabel());
        }
    }

    /** 白名单列赋值（值做 SQL 字面量转义），供条件 UPDATE 使用。 */
    private String buildUpdates(Company company) {
        StringBuilder sql = new StringBuilder();
        appendUpdate(sql, "company_name", sqlLiteral(company.getCompanyName()));
        appendUpdate(sql, "normalized_name", sqlLiteral(company.getNormalizedName()));
        appendUpdate(sql, "legal_name", sqlLiteral(company.getLegalName()));
        appendUpdate(sql, "website", sqlLiteral(company.getWebsite()));
        appendUpdate(sql, "domain", sqlLiteral(company.getDomain()));
        appendUpdate(sql, "country_code", sqlLiteral(company.getCountryCode()));
        appendUpdate(sql, "country_name", sqlLiteral(company.getCountryName()));
        appendUpdate(sql, "region", sqlLiteral(company.getRegion()));
        appendUpdate(sql, "city", sqlLiteral(company.getCity()));
        appendUpdate(sql, "address", sqlLiteral(company.getAddress()));
        appendUpdate(sql, "industry", sqlLiteral(company.getIndustry()));
        appendUpdate(sql, "company_type", sqlLiteral(company.getCompanyType()));
        appendUpdate(sql, "employee_size", sqlLiteral(company.getEmployeeSize()));
        appendUpdate(sql, "annual_revenue", company.getAnnualRevenue() == null ? null
                : sqlLiteral(company.getAnnualRevenue().toPlainString()));
        appendUpdate(sql, "currency", sqlLiteral(company.getCurrency()));
        appendUpdate(sql, "description", sqlLiteral(company.getDescription()));
        appendUpdate(sql, "products", sqlLiteral(company.getProducts()));
        appendUpdate(sql, "pcb_related", company.getPcbRelated() == null ? null
                : sqlLiteral(String.valueOf(company.getPcbRelated())));
        appendUpdate(sql, "lead_score", company.getLeadScore() == null ? null
                : sqlLiteral(String.valueOf(company.getLeadScore())));
        appendUpdate(sql, "lead_grade", sqlLiteral(company.getLeadGrade()));
        appendUpdate(sql, "lead_status", sqlLiteral(company.getLeadStatus()));
        appendUpdate(sql, "source", sqlLiteral(company.getSource()));
        appendUpdate(sql, "source_label", sqlLiteral(company.getSourceLabel()));
        appendUpdate(sql, "revenue_period", sqlLiteral(company.getRevenuePeriod()));
        appendUpdate(sql, "revenue_source", sqlLiteral(company.getRevenueSource()));
        appendUpdate(sql, "email", sqlLiteral(company.getEmail()));
        appendUpdate(sql, "last_contact_at", company.getLastContactAt() == null ? null
                : sqlLiteral(company.getLastContactAt().toString()));
        appendUpdate(sql, "next_followup_at", company.getNextFollowupAt() == null ? null
                : sqlLiteral(company.getNextFollowupAt().toString()));
        return sql.toString();
    }

    private void appendUpdate(StringBuilder sql, String column, String value) {
        if (value == null) {
            return;
        }
        if (!sql.isEmpty()) {
            sql.append(", ");
        }
        sql.append(column).append(" = ").append(value);
    }

    private String sqlLiteral(String value) {
        if (value == null) {
            return null;
        }
        return "'" + value.replace("'", "''") + "'";
    }

    private Map<String, String> captureBefore(Company company) {
        Map<String, String> before = new LinkedHashMap<>();
        before.put("companyName", company.getCompanyName());
        before.put("legalName", company.getLegalName());
        before.put("website", company.getWebsite());
        before.put("domain", company.getDomain());
        before.put("countryCode", company.getCountryCode());
        before.put("countryName", company.getCountryName());
        before.put("region", company.getRegion());
        before.put("city", company.getCity());
        before.put("address", company.getAddress());
        before.put("industry", company.getIndustry());
        before.put("companyType", company.getCompanyType());
        before.put("employeeSize", company.getEmployeeSize());
        before.put("annualRevenue", company.getAnnualRevenue() == null ? null
                : company.getAnnualRevenue().toPlainString());
        before.put("currency", company.getCurrency());
        before.put("description", company.getDescription());
        before.put("products", company.getProducts());
        before.put("pcbRelated", company.getPcbRelated() == null ? null : String.valueOf(company.getPcbRelated()));
        before.put("leadScore", company.getLeadScore() == null ? null : String.valueOf(company.getLeadScore()));
        before.put("leadGrade", company.getLeadGrade());
        before.put("leadStatus", company.getLeadStatus());
        before.put("source", company.getSource());
        before.put("sourceLabel", company.getSourceLabel());
        before.put("revenuePeriod", company.getRevenuePeriod());
        before.put("revenueSource", company.getRevenueSource());
        before.put("email", company.getEmail());
        before.put("lastContactAt", company.getLastContactAt() == null ? null
                : company.getLastContactAt().toString());
        before.put("nextFollowupAt", company.getNextFollowupAt() == null ? null
                : company.getNextFollowupAt().toString());
        return before;
    }

    private List<CompanyRowChangeDto> changesOf(Map<String, String> before, Company company) {
        List<CompanyRowChangeDto> changes = new ArrayList<>();
        addChange(changes, "companyName", before.get("companyName"), company.getCompanyName());
        addChange(changes, "legalName", before.get("legalName"), company.getLegalName());
        addChange(changes, "website", before.get("website"), company.getWebsite());
        addChange(changes, "domain", before.get("domain"), company.getDomain());
        addChange(changes, "countryCode", before.get("countryCode"), company.getCountryCode());
        addChange(changes, "countryName", before.get("countryName"), company.getCountryName());
        addChange(changes, "region", before.get("region"), company.getRegion());
        addChange(changes, "city", before.get("city"), company.getCity());
        addChange(changes, "address", before.get("address"), company.getAddress());
        addChange(changes, "industry", before.get("industry"), company.getIndustry());
        addChange(changes, "companyType", before.get("companyType"), company.getCompanyType());
        addChange(changes, "employeeSize", before.get("employeeSize"), company.getEmployeeSize());
        addChange(changes, "annualRevenue", before.get("annualRevenue"),
                company.getAnnualRevenue() == null ? null : company.getAnnualRevenue().toPlainString());
        addChange(changes, "currency", before.get("currency"), company.getCurrency());
        addChange(changes, "description", before.get("description"), company.getDescription());
        addChange(changes, "products", before.get("products"), company.getProducts());
        addChange(changes, "pcbRelated", before.get("pcbRelated"),
                company.getPcbRelated() == null ? null : String.valueOf(company.getPcbRelated()));
        addChange(changes, "leadScore", before.get("leadScore"),
                company.getLeadScore() == null ? null : String.valueOf(company.getLeadScore()));
        addChange(changes, "leadGrade", before.get("leadGrade"), company.getLeadGrade());
        addChange(changes, "leadStatus", before.get("leadStatus"), company.getLeadStatus());
        addChange(changes, "source", before.get("source"), company.getSource());
        addChange(changes, "sourceLabel", before.get("sourceLabel"), company.getSourceLabel());
        addChange(changes, "revenuePeriod", before.get("revenuePeriod"), company.getRevenuePeriod());
        addChange(changes, "revenueSource", before.get("revenueSource"), company.getRevenueSource());
        addChange(changes, "email", before.get("email"), company.getEmail());
        addChange(changes, "lastContactAt", before.get("lastContactAt"),
                company.getLastContactAt() == null ? null : company.getLastContactAt().toString());
        addChange(changes, "nextFollowupAt", before.get("nextFollowupAt"),
                company.getNextFollowupAt() == null ? null : company.getNextFollowupAt().toString());
        return changes;
    }

    private void addChange(List<CompanyRowChangeDto> changes, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            changes.add(new CompanyRowChangeDto(field, before, after));
        }
    }

    private CompanyStatsDto toStatsDto(CompanyMapper.CompanyGradeAggregate aggregate, long archived) {
        long total = aggregate == null ? 0 : aggregate.getTotal();
        long a = aggregate == null ? 0 : aggregate.getA();
        long b = aggregate == null ? 0 : aggregate.getB();
        long c = aggregate == null ? 0 : aggregate.getC();
        long d = aggregate == null ? 0 : aggregate.getD();
        long unknown = aggregate == null ? 0 : aggregate.getUnknown();
        return new CompanyStatsDto(total, a, b, c, d, unknown, archived);
    }

    private CompanyRowDto toRowDto(Company company) {
        if (company.getCompleteness() == null) {
            company.setCompleteness(completeness(company));
        }
        int contactCount = company.getContactCount() == null ? 0 : company.getContactCount();
        return CompanyRowDto.from(company, contactCount);
    }

    private CompanySourceRowDto toSourceRowDto(CompanySource source) {
        CompanySourceRowDto dto = new CompanySourceRowDto();
        dto.setRawId(source.getRawId());
        dto.setSourceType(source.getSourceType());
        dto.setSourceLabel(source.getSourceLabel());
        dto.setProvider(source.getProvider());
        dto.setSourceUrl(source.getSourceUrl());
        dto.setProviderRecordId(source.getProviderRecordId());
        dto.setCollectedAt(source.getCollectedAt());
        dto.setLicenseBasis(source.getLicenseBasis());
        dto.setLink(source.getLink());
        dto.setTaskId(source.getTaskId());
        dto.setImportId(source.getImportId());
        dto.setStatus(source.getStatus());
        dto.setMergedCompanyId(source.getMergedCompanyId());
        return dto;
    }

    private CompanyTimelineEventDto toTimelineEventDto(AuditEvent event) {
        CompanyTimelineEventDto dto = new CompanyTimelineEventDto();
        dto.setAt(event.getOccurredAt());
        dto.setCategory(categoryFor(event.getAction()));
        dto.setType(event.getAction());
        dto.setTitle(titleFor(event));
        dto.setDetail(event.getAfterData() == null ? null : String.valueOf(event.getAfterData()));
        dto.setRef(refFor(event));
        dto.setTone(toneFor(event));
        return dto;
    }

    private CompanyTimelineEventDto toSourceTimelineEvent(CompanySource source, Company company) {
        CompanyTimelineEventDto dto = new CompanyTimelineEventDto();
        dto.setAt(source.getCollectedAt());
        dto.setCategory("DISCOVERY");
        dto.setType("source.imported");
        dto.setTitle(source.getSourceLabel() == null ? "来源记录" : source.getSourceLabel());
        dto.setDetail(source.getProvider());
        dto.setRef(new CompanyTimelineEventDto.Ref("source", source.getRawId(), null));
        dto.setTone("info");
        return dto;
    }

    private String titleFor(AuditEvent event) {
        return switch (event.getAction()) {
            case "company.created" -> "创建公司";
            case "company.updated" -> "更新公司";
            case "company.archived" -> "归档公司";
            case "company.restored" -> "恢复公司";
            default -> "公司变更";
        };
    }

    private CompanyTimelineEventDto.Ref refFor(AuditEvent event) {
        return new CompanyTimelineEventDto.Ref("company", String.valueOf(event.getEntityId()), null);
    }

    private String categoryFor(String action) {
        // M1 审计表没有 category 列：公司事件一律 CRM；TRADE/EMAIL/AI 等分类在 M2–M4 落表后补充。
        return "CRM";
    }

    private String toneFor(AuditEvent event) {
        return switch (event.getAction()) {
            case "company.created", "company.restored" -> "success";
            case "company.archived" -> "danger";
            case "company.updated" -> "warning";
            default -> "info";
        };
    }

    /** 完整度：14 个事实字段的填充率（0–100）。 */
    private int completeness(Company company) {
        int filled = 0;
        if (nonBlank(company.getCompanyName())) {
            filled++;
        }
        if (nonBlank(company.getWebsite())) {
            filled++;
        }
        if (nonBlank(company.getCountryCode())) {
            filled++;
        }
        if (nonBlank(company.getCountryName())) {
            filled++;
        }
        if (nonBlank(company.getCity())) {
            filled++;
        }
        if (nonBlank(company.getAddress())) {
            filled++;
        }
        if (nonBlank(company.getIndustry())) {
            filled++;
        }
        if (nonBlank(company.getCompanyType())) {
            filled++;
        }
        if (nonBlank(company.getDescription())) {
            filled++;
        }
        if (nonBlank(company.getProducts())) {
            filled++;
        }
        if (nonBlank(company.getEmail())) {
            filled++;
        }
        if (nonBlank(company.getSourceLabel())) {
            filled++;
        }
        if (company.getLeadScore() != null && company.getLeadScore() > 0) {
            filled++;
        }
        if (nonBlank(company.getLegalName())) {
            filled++;
        }
        return (int) Math.round(filled * 100.0 / 14);
    }

    private boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private BigDecimal parseRevenue(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException ex) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("annualRevenue", "INVALID_VALUE", "annualRevenue must be a decimal number").build(),
                    "annualRevenue must be a decimal number");
        }
    }

    private String normalizeDomain(String website) {
        if (website == null || website.isBlank()) {
            return null;
        }
        String host = website.trim().toLowerCase();
        int scheme = host.indexOf("://");
        if (scheme >= 0) {
            host = host.substring(scheme + 3);
        }
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        return host.isEmpty() ? null : host;
    }

    private void audit(AuthenticatedOwner owner, Long entityId, String action,
                       Map<String, String> before, Company after) {
        auditEventMapper.insert(IdWorker.getId(), owner.requireOwnerId(), "company", entityId, action,
                owner.requireUserId(), currentRequestId(), toJson(before), toJson(after), Instant.now());
    }

    /** 审计 JSONB 列以 JSON 文本写入。 */
    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize audit payload", ex);
        }
    }

    private String currentRequestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object requestId = request.getAttribute("requestId");
            if (requestId != null) {
                return String.valueOf(requestId);
            }
        }
        return null;
    }

    private void writeSourceRecord(AuthenticatedOwner owner, Company company, String note) {
        if (note == null || note.isBlank()) {
            return;
        }
        CompanySource source = new CompanySource();
        source.setId(IdWorker.getId());
        source.setOwnerId(owner.requireOwnerId());
        source.setCompanyId(company.getId());
        source.setSourceType(company.getSource() == null ? "MANUAL" : company.getSource());
        source.setSourceLabel(note);
        source.setProvider(null);
        source.setSourceUrl(company.getWebsite());
        source.setProviderRecordId(null);
        source.setCollectedAt(company.getCreatedAt() == null ? null
                : company.getCreatedAt().toInstant());
        source.setLicenseBasis(null);
        source.setLink(note);
        source.setRawId(String.valueOf(company.getId()));
        source.setTaskId(null);
        source.setImportId(null);
        source.setStatus("ACTIVE");
        source.setMergedCompanyId(null);
        companySourceMapper.insert(source);
    }
}
