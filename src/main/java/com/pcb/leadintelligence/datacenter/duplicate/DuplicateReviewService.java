package com.pcb.leadintelligence.datacenter.duplicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.crm.domain.CompanySource;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.datacenter.domain.DuplicateDecision;
import com.pcb.leadintelligence.datacenter.domain.DuplicateReviewCase;
import com.pcb.leadintelligence.datacenter.mapper.CompanyMergeMapper;
import com.pcb.leadintelligence.datacenter.mapper.DuplicateDecisionMapper;
import com.pcb.leadintelligence.datacenter.mapper.DuplicateReviewCaseMapper;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import com.pcb.leadintelligence.datacenter.util.SnowflakeId;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 疑似重复人工复核服务（API-CONTRACT §3.2 Review list + 人工处置）。
 *
 * <p>处置语义对齐原型 mock-datacenter.js：
 * <ul>
 *   <li>KEEP_B：保留 B 记录，A 归档（archiveCompany）。</li>
 *   <li>MERGE：字段级合并后保留 A，B 归档（mergeCompanies）。</li>
 *   <li>SKIP：不合并，案件标记 skipped。</li>
 * </ul>
 * 每次处置写 duplicate_decisions（谁、何时、什么动作、合并了哪些字段）——来源回溯。
 */
@Service
public class DuplicateReviewService {

    private static final Logger log = LoggerFactory.getLogger(DuplicateReviewService.class);

    private final DuplicateReviewCaseMapper caseMapper;
    private final DuplicateDecisionMapper decisionMapper;
    private final CompanyMergeMapper companyMergeMapper;
    private final CompanyMapper companyMapper;
    private final CompanySourceMapper companySourceMapper;
    private final RawRecordMapper rawRecordMapper;
    private final ObjectMapper objectMapper;

    public DuplicateReviewService(DuplicateReviewCaseMapper caseMapper,
                                  DuplicateDecisionMapper decisionMapper,
                                  CompanyMergeMapper companyMergeMapper,
                                  CompanyMapper companyMapper,
                                  CompanySourceMapper companySourceMapper,
                                  RawRecordMapper rawRecordMapper,
                                  ObjectMapper objectMapper) {
        this.caseMapper = caseMapper;
        this.decisionMapper = decisionMapper;
        this.companyMergeMapper = companyMergeMapper;
        this.companyMapper = companyMapper;
        this.companySourceMapper = companySourceMapper;
        this.rawRecordMapper = rawRecordMapper;
        this.objectMapper = objectMapper;
    }

    /** 案件列表（owner 限定）。 */
    @Transactional(readOnly = true)
    public List<DuplicateReviewCase> list(long ownerId, int limit, int offset) {
        return caseMapper.findPageByOwner(ownerId, limit, offset);
    }

    @Transactional(readOnly = true)
    public long count(long ownerId) {
        return caseMapper.countByOwner(ownerId);
    }

    /** 案件详情（含处置决策链）。 */
    @Transactional(readOnly = true)
    public DuplicateReviewCase detail(long ownerId, long caseId) {
        DuplicateReviewCase found = caseMapper.findByOwnerAndId(ownerId, caseId);
        if (found == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "疑似重复案件不存在: " + caseId);
        }
        return found;
    }

    /**
     * 人工处置。
     *
     * @param action keep_b / merge / skip
     * @param mergeFields merge 时的字段选择（哪些字段取 B 的值）
     */
    @Transactional
    public DuplicateReviewCase resolve(long ownerId, long caseId, String action,
                                       Long actorUserId, String note,
                                       Map<String, Object> mergeFields) {
        DuplicateReviewCase found = detail(ownerId, caseId);
        if (!"OPEN".equals(found.getStatus())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "案件已处置，不能重复处置: " + caseId);
        }
        OffsetDateTime at = OffsetDateTime.now();
        switch (action) {
            case "keep_b" -> resolveKeepB(ownerId, found, at, note);
            case "merge" -> resolveMerge(ownerId, found, at, note, mergeFields);
            case "skip" -> resolveSkip(ownerId, found, at, note);
            default -> throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                    "未知处置动作: " + action);
        }
        String newStatus = actionToStatus(action);
        caseMapper.updateStatus(ownerId, caseId, newStatus);
        DuplicateReviewCase updated = caseMapper.findByOwnerAndId(ownerId, caseId);
        updated.setStatus(newStatus);
        return updated;
    }

    /** KEEP_B：保留 B（b_raw_id 对应记录），A（已有公司）归档。 */
    private void resolveKeepB(long ownerId, DuplicateReviewCase found,
                             OffsetDateTime at, String note) {
        Long aCompanyId = found.getACompanyId();
        if (aCompanyId != null) {
            companyMergeMapper.archiveLoser(ownerId, aCompanyId, null,
                    "duplicate_review_keep_b", at);
        }
        Long bRawId = found.getBRawId();
        if (bRawId != null) {
            RawRecord bRaw = rawRecordMapper.findByOwnerAndId(ownerId, bRawId);
            if (bRaw != null && bRaw.getCompanyId() == null) {
                long companyId = createBCompany(ownerId, bRaw, at);
                rawRecordMapper.updateCompanyId(bRawId, ownerId, "LINKED", companyId);
            }
        }
        writeDecision(ownerId, found.getId(), "KEEP_B", at, note, null, "b_kept");
    }

    /** 从 B 原始记录建公司（keep_b 处置），并写 company_sources 来源行。 */
    private long createBCompany(long ownerId, RawRecord raw, OffsetDateTime at) {
        long companyId = SnowflakeId.next();
        Map<String, Object> fields = parseMap(raw.getPayload());
        Company company = new Company();
        company.setId(companyId);
        company.setOwnerId(ownerId);
        company.setCompanyName(firstNonBlank(fields.get("companyName"), fields.get("name")));
        company.setNormalizedName(String.valueOf(company.getCompanyName()).toLowerCase());
        company.setWebsite(str(fields.get("website")));
        company.setDomain(str(fields.get("domain")));
        company.setCountryCode(str(fields.get("countryCode")));
        company.setEmail(str(fields.get("email")));
        company.setPcbRelated(false);
        company.setLeadScore(0);
        company.setLeadGrade(null);
        company.setLeadStatus("NEW");
        company.setSource("IMPORT");
        company.setSourceLabel(raw.getProvider());
        company.setVersion(1L);
        company.setState("active");
        company.setCreatedAt(at);
        company.setUpdatedAt(at);
        companyMapper.insert(company);
        CompanySource source = new CompanySource();
        source.setId(SnowflakeId.next());
        source.setOwnerId(ownerId);
        source.setCompanyId(companyId);
        source.setRawId(String.valueOf(raw.getId()));
        source.setSourceType(raw.getSourceType());
        source.setProvider(raw.getProvider());
        source.setSourceUrl(raw.getSourceUrl());
        source.setProviderRecordId(raw.getProviderRecordId());
        source.setLicenseBasis(raw.getLicenseBasis());
        source.setTaskId(raw.getTaskId() == null ? null : String.valueOf(raw.getTaskId()));
        source.setStatus("active");
        source.setCollectedAt(at.toInstant());
        source.setCreatedAt(at.toInstant());
        companySourceMapper.insert(source);
        return companyId;
    }

    private static String firstNonBlank(Object... values) {
        for (Object value : values) {
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    /** MERGE：字段级合并后保留 A，B（b_raw_id）归档，b_company_id 指向 A。 */
    private void resolveMerge(long ownerId, DuplicateReviewCase found,
                              OffsetDateTime at, String note, Map<String, Object> mergeFields) {
        Long aCompanyId = found.getACompanyId();
        Long bRawId = found.getBRawId();
        if (aCompanyId == null || bRawId == null) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "案件缺少合并双方: caseId=" + found.getId());
        }
        // B 若已建公司（linked/created 路径），先归档 B 公司，A 吸收其来源与联系人
        // （原型 mergeCompanies 语义：keep 吸收 loser 的 sources 与 contacts）。
        RawRecord bRaw = rawRecordMapper.findByOwnerAndId(ownerId, bRawId);
        if (bRaw != null) {
            Long bCompanyId = bRaw.getCompanyId();
            if (bCompanyId != null && !bCompanyId.equals(aCompanyId)) {
                companyMergeMapper.archiveLoser(ownerId, bCompanyId, aCompanyId,
                        "duplicate_review_merge", at);
                companyMergeMapper.reassignContacts(ownerId, bCompanyId, aCompanyId, at);
                companyMergeMapper.copySources(ownerId, bCompanyId, aCompanyId);
                companyMergeMapper.reassignRawRecords(ownerId, bCompanyId, aCompanyId, at);
            }
        }
        // 字段级合并：mergeFields 指定的字段从 B 覆盖到 A
        if (mergeFields != null && !mergeFields.isEmpty()) {
            applyMergeFields(ownerId, aCompanyId, mergeFields, at);
        }
        writeDecision(ownerId, found.getId(), "MERGE", at, note, mergeFields, "merged_into_a");
    }

    private void applyMergeFields(long ownerId, long companyId,
                                  Map<String, Object> mergeFields, OffsetDateTime at) {
        // mergeFields 的 value 为 B 侧字段值；按契约字段白名单覆盖到 A（CompanyMergeMapper.applyFields）。
        companyMergeMapper.applyFields(ownerId, companyId, str(mergeFields.get("companyName")),
                str(mergeFields.get("domain")), str(mergeFields.get("email")),
                str(mergeFields.get("countryCode")), str(mergeFields.get("countryName")),
                str(mergeFields.get("companyType")), str(mergeFields.get("phone")),
                str(mergeFields.get("website")), at);
        log.info("合并字段应用: companyId={} fields={}", companyId, mergeFields.keySet());
    }

    private void resolveSkip(long ownerId, DuplicateReviewCase found,
                              OffsetDateTime at, String note) {
        writeDecision(ownerId, found.getId(), "SKIP", at, note, null, "skipped");
    }

    private void writeDecision(long ownerId, long caseId, String action,
                               OffsetDateTime at, String note,
                               Map<String, Object> fields, String result) {
        DuplicateDecision decision = new DuplicateDecision();
        decision.setId(SnowflakeId.next());
        decision.setOwnerId(ownerId);
        decision.setCaseId(caseId);
        decision.setAction(action);
        decision.setAt(at);
        decision.setNote(note);
        decision.setFields(jsonNullable(fields));
        decision.setResult(json(Map.of("status", result)));
        decisionMapper.insert(decision.getId(), decision.getOwnerId(), decision.getCaseId(),
                decision.getAction(), decision.getAt(), null, note,
                decision.getFields(), decision.getResult());
    }

    private String actionToStatus(String action) {
        return switch (action) {
            case "keep_b", "merge", "skip" -> "RESOLVED";
            default -> "OPEN";
        };
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private String jsonNullable(Object value) {
        return value == null ? null : json(value);
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) map;
                return typed;
            }
            return new LinkedHashMap<>();
        } catch (Exception e) {
            throw new IllegalStateException("JSON 解析失败: " + json, e);
        }
    }
}
