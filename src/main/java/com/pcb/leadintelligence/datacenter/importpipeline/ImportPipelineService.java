package com.pcb.leadintelligence.datacenter.importpipeline;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.crm.domain.AuditEvent;
import com.pcb.leadintelligence.crm.domain.CompanySource;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.datacenter.classify.PcbClassifier;
import com.pcb.leadintelligence.datacenter.domain.DuplicateReviewCase;
import com.pcb.leadintelligence.datacenter.domain.ImportBatchRow;
import com.pcb.leadintelligence.datacenter.domain.NormalizedVersion;
import com.pcb.leadintelligence.datacenter.mapper.CompanyMergeMapper;
import com.pcb.leadintelligence.datacenter.mapper.DuplicateReviewCaseMapper;
import com.pcb.leadintelligence.datacenter.mapper.ImportBatchRowMapper;
import com.pcb.leadintelligence.datacenter.normalize.NormalizationService;
import com.pcb.leadintelligence.datacenter.util.SnowflakeId;
import com.pcb.leadintelligence.leadgen.domain.ImportBatch;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import com.pcb.leadintelligence.leadgen.mapper.ImportBatchMapper;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入管道（API-CONTRACT §3.2 Import / J12 统一导入管道）。
 *
 * <p>移植原型 importFromPayload 语义并补齐契约要求：
 * <ul>
 *   <li>每条记录先标准化（NormalizedVersion 首版，批次共用一个 ruleVersion）；</li>
 *   <li>再分类（PcbClassifier，isPcbManufacturer 判定结果写进行账本 values）；</li>
 *   <li>再查重：域名命中 → linked（关联已有公司，不新建）；归一化名称命中 → similar
 *       （建疑似重复案件，不自动关联）；否则 created（新建公司 + 来源记录）；</li>
 *   <li>每条记录落 import_batch_rows（结果可从批次页查回）；批次汇总回写 import_batches。</li>
 * </ul>
 *
 * <p>原始记录推进后 processing_status 回写（IMPORTED/LINKED/IN_REVIEW），
 * 幂等：已在导入态/复核态的记录直接跳过（不重复推进）。
 */
@Service
public class ImportPipelineService {

    private static final Logger log = LoggerFactory.getLogger(ImportPipelineService.class);
    private static final String RULE_VERSION = "j12-normalize-rules";

    private final RawRecordMapper rawRecordMapper;
    private final NormalizationService normalizationService;
    private final PcbClassifier classifier;
    private final CompanyMapper companyMapper;
    private final CompanySourceMapper companySourceMapper;
    private final CompanyMergeMapper companyMergeMapper;
    private final DuplicateReviewCaseMapper caseMapper;
    private final ImportBatchMapper batchMapper;
    private final ImportBatchRowMapper batchRowMapper;
    private final AuditEventMapper auditEventMapper;
    private final ObjectMapper objectMapper;

    public ImportPipelineService(RawRecordMapper rawRecordMapper,
                                 NormalizationService normalizationService,
                                 PcbClassifier classifier,
                                 CompanyMapper companyMapper,
                                 CompanySourceMapper companySourceMapper,
                                 CompanyMergeMapper companyMergeMapper,
                                 DuplicateReviewCaseMapper caseMapper,
                                 ImportBatchMapper batchMapper,
                                 ImportBatchRowMapper batchRowMapper,
                                 AuditEventMapper auditEventMapper,
                                 ObjectMapper objectMapper) {
        this.rawRecordMapper = rawRecordMapper;
        this.normalizationService = normalizationService;
        this.classifier = classifier;
        this.companyMapper = companyMapper;
        this.companySourceMapper = companySourceMapper;
        this.companyMergeMapper = companyMergeMapper;
        this.caseMapper = caseMapper;
        this.batchMapper = batchMapper;
        this.batchRowMapper = batchRowMapper;
        this.auditEventMapper = auditEventMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 批次处理：把一批原始记录推进 CRM（标准化 → 分类 → 查重 → 公司入库）。
     *
     * @return 逐行结果（outcome: created/linked/similar/invalid/failed/skipped）
     */
    @Transactional
    public List<ImportBatchRow> processBatch(long ownerId, long batchId, List<Long> rawIds) {
        ImportBatch batch = batchMapper.findByOwnerAndId(ownerId, batchId);
        if (batch == null) {
            throw new IllegalArgumentException("导入批次不存在: " + batchId);
        }
        List<ImportBatchRow> rows = new ArrayList<>();
        for (int i = 0; i < rawIds.size(); i++) {
            RawRecord raw = rawRecordMapper.findByOwnerAndId(ownerId, rawIds.get(i));
            if (raw == null) {
                rows.add(failedRow(ownerId, batchId, i + 1, rawIds.get(i), "原始记录不存在"));
                continue;
            }
            String status = raw.getProcessingStatus();
            if ("IMPORTED".equals(status) || "LINKED".equals(status)) {
                rows.add(skippedRow(ownerId, batchId, i + 1, raw, "已导入过（幂等跳过）"));
                continue;
            }
            if ("IN_REVIEW".equals(status) || "REVIEW".equals(status)) {
                rows.add(skippedRow(ownerId, batchId, i + 1, raw, "已在复核队列（幂等跳过）"));
                continue;
            }
            rows.add(processRow(ownerId, raw, batchId, i + 1));
        }
        writeBatchLedger(ownerId, batchId, rows);
        return rows;
    }

    /** 单条处理（供 RawDataService 单条导入复用同一管道语义）。 */
    @Transactional
    public ImportBatchRow processSingle(long ownerId, RawRecord raw) {
        return processRow(ownerId, raw, 0L, 0);
    }

    /** 单条记录处理：标准化 → 分类 → 查重 → 写公司/案件/来源。 */
    private ImportBatchRow processRow(long ownerId, RawRecord raw, long batchId, int rowNo) {
        ImportBatchRow row = new ImportBatchRow();
        row.setId(SnowflakeId.next());
        row.setOwnerId(ownerId);
        row.setBatchId(batchId);
        row.setRowNo(rowNo);
        row.setRawId(raw.getId());
        row.setLabel(firstNonBlank(str(raw.getResultId()), raw.getProvider()));
        row.setCreatedAt(OffsetDateTime.now());
        try {
            // 1) 标准化（首版）
            NormalizedVersion version = normalizationService.ensureFirstVersion(ownerId, raw);
            Map<String, Object> fields = parseMap(version.getFields());
            String companyName = str(fields.get("companyName"));
            String domain = str(fields.get("domain"));
            String companyType = str(fields.get("companyType"));
            String website = str(fields.get("website"));

            // 2) 校验：companyName 必填
            if (companyName.isBlank()) {
                row.setOutcome("FAILED");
                row.setMessage("公司名称为空");
                return row;
            }

            // 3) 分类（PCB 判定，结果写入 values 供前端展示）
            PcbClassifier.ClassificationEvidence evidence =
                    classifier.classify(companyType, companyName, domain, website);
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("companyName", companyName);
            values.put("domain", domain);
            values.put("companyType", companyType);
            values.put("isPcbManufacturer", evidence.isPcbManufacturer());
            values.put("evidenceRule", evidence.rule());
            row.setValues(json(values));

            // 4) 查重：域名命中 → linked；归一化名称命中 → similar；否则 created
            Long domainHolder = companyMapper.findDomainHolder(ownerId, domain, null);
            if (domainHolder != null) {
                writeSource(ownerId, domainHolder, raw, "IMPORT");
                rawRecordMapper.updateCompanyId(raw.getId(), ownerId, "LINKED", domainHolder);
                row.setCompanyId(domainHolder);
                row.setOutcome("LINKED");
                row.setMessage("域名命中已有公司，已关联");
                return row;
            }
            Long nameHolder = companyMapper.findNormalizedNameHolder(ownerId, companyName);
            if (nameHolder != null) {
                DuplicateReviewCase caseRow = createSimilarCase(ownerId, raw, companyName, nameHolder, evidence);
                row.setCaseId(caseRow.getId());
                rawRecordMapper.updateCompanyId(raw.getId(), ownerId, "IN_REVIEW", nameHolder);
                row.setOutcome("REVIEW");
                row.setMessage("归一化名称命中疑似重复，已送人工复核");
                return row;
            }
            // 5) 新建公司
            long companyId = createCompany(ownerId, raw, fields, evidence);
            writeSource(ownerId, companyId, raw, "IMPORT");
            rawRecordMapper.updateCompanyId(raw.getId(), ownerId, "IMPORTED", companyId);
            row.setCompanyId(companyId);
            row.setOutcome("CREATED");
            row.setMessage("已创建公司");
            return row;
        } catch (Exception ex) {
            log.error("导入行失败: rawId={} row={}", raw.getId(), rowNo, ex);
            row.setOutcome("FAILED");
            row.setMessage(ex.getMessage() == null ? "处理失败" : ex.getMessage());
            return row;
        }
    }

    /** 疑似重复案件（similar）：a=已有公司，b=新记录。 */
    private DuplicateReviewCase createSimilarCase(long ownerId, RawRecord raw, String companyName,
                                                 Long aCompanyId,
                                                 PcbClassifier.ClassificationEvidence evidence) {
        DuplicateReviewCase caseRow = new DuplicateReviewCase();
        caseRow.setId(SnowflakeId.next());
        caseRow.setOwnerId(ownerId);
        caseRow.setType("similar");
        caseRow.setStatus("pending");
        caseRow.setScore(88);
        caseRow.setConfidence("high");
        Map<String, Object> evidenceMap = new LinkedHashMap<>();
        evidenceMap.put("rule", "normalized_name_match");
        evidenceMap.put("normalizedName", companyName);
        evidenceMap.put("aCompanyId", aCompanyId);
        evidenceMap.put("bRawId", raw.getId());
        caseRow.setEvidence(json(evidenceMap));
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("companyId", aCompanyId);
        a.put("companyName", companyName);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("rawId", raw.getId());
        b.put("companyName", companyName);
        caseRow.setA(json(a));
        caseRow.setB(json(b));
        caseRow.setACompanyId(aCompanyId);
        caseRow.setBRawId(raw.getId());
        caseRow.setCreatedAt(OffsetDateTime.now());
        caseMapper.insertCase(caseRow.getId(), caseRow.getOwnerId(), caseRow.getType(), caseRow.getStatus(),
                caseRow.getScore(), caseRow.getConfidence(), json(evidenceMap), json(a), json(b),
                caseRow.getACompanyId(), caseRow.getBRawId(), null, caseRow.getCreatedAt());
        return caseRow;
    }

    /** 新建公司（原始记录导入路径：与 CompanyService.create 同一张表同一套字段）。 */
    private long createCompany(long ownerId, RawRecord raw, Map<String, Object> fields,
                               PcbClassifier.ClassificationEvidence evidence) {
        Company company = new Company();
        company.setId(SnowflakeId.next());
        company.setOwnerId(ownerId);
        company.setCompanyName(str(fields.get("companyName")));
        company.setNormalizedName(str(fields.get("companyName")).toLowerCase());
        company.setWebsite(str(fields.get("website")));
        company.setDomain(str(fields.get("domain")));
        company.setCountryCode(str(fields.get("countryCode")));
        company.setCompanyType(str(fields.get("companyType")));
        company.setEmail(str(fields.get("email")));
        company.setPcbRelated(evidence.isPcbManufacturer());
        company.setLeadScore(0);
        company.setLeadGrade(null);
        company.setLeadStatus("NEW");
        company.setSource("IMPORT");
        company.setSourceLabel(str(fields.get("label")));
        company.setVersion(1L);
        company.setState("active");
        OffsetDateTime now = OffsetDateTime.now();
        company.setCreatedAt(now);
        company.setUpdatedAt(now);
        companyMapper.insert(company);
        auditImport(ownerId, company.getId(), "company.created_by_import", fields);
        return company.getId();
    }

    /** 写来源记录（原始记录 → 公司来源回溯）。 */
    private void writeSource(long ownerId, long companyId, RawRecord raw, String sourceType) {
        CompanySource source = new CompanySource();
        source.setId(SnowflakeId.next());
        source.setOwnerId(ownerId);
        source.setCompanyId(companyId);
        source.setRawId(raw.getId() == null ? null : String.valueOf(raw.getId()));
        source.setSourceType(sourceType);
        source.setSourceLabel(raw.getResultId() == null ? raw.getProvider() : String.valueOf(raw.getResultId()));
        source.setProvider(raw.getProvider());
        source.setSourceUrl(raw.getSourceUrl());
        source.setProviderRecordId(raw.getProviderRecordId());
        source.setCollectedAt(raw.getCollectedAt() == null
                ? OffsetDateTime.now().toInstant() : raw.getCollectedAt().toInstant());
        source.setLicenseBasis(raw.getLicenseBasis());
        source.setImportId(raw.getIdempotencyKey());
        source.setStatus("ACTIVE");
        source.setCreatedAt(Instant.now());
        companySourceMapper.insert(source);
    }

    /** 导入创建公司的审计事件（来源回溯：谁在何时导入了这条记录）。 */
    private void auditImport(long ownerId, long companyId, String action, Map<String, Object> fields) {
        AuditEvent event = new AuditEvent();
        event.setId(SnowflakeId.next());
        event.setOwnerId(ownerId);
        event.setEntityType("company");
        event.setEntityId(companyId);
        event.setAction(action);
        event.setOccurredAt(Instant.now());
        auditEventMapper.insert(event.getId(), event.getOwnerId(), event.getEntityType(),
                event.getEntityId(), event.getAction(), null, null, "{}", json(fields),
                event.getOccurredAt());
    }

    /** 批次行级账本 + 批次汇总回写（结果可从批次页查回）。 */
    private void writeBatchLedger(long ownerId, long batchId, List<ImportBatchRow> rows) {
        int created = 0;
        int linked = 0;
        int review = 0;
        int skipped = 0;
        int failed = 0;
        for (ImportBatchRow row : rows) {
            batchRowMapper.insert(row.getId(), row.getOwnerId(), row.getBatchId(), row.getRowNo(),
                    row.getRawId(), row.getLabel(), row.getOutcome(), row.getMessage(),
                    row.getCompanyId(), row.getCaseId(), row.getValues(), row.getCreatedAt());
            switch (row.getOutcome()) {
                case "CREATED", "LINKED" -> created++;
                case "REVIEW" -> review++;
                case "SKIPPED" -> skipped++;
                case "FAILED" -> failed++;
                default -> {
                }
            }
        }
        ImportBatch batch = batchMapper.findByOwnerAndId(ownerId, batchId);
        String status = deriveStatus(created, linked, review, skipped, failed);
        batchMapper.updateStats(batchId, ownerId, created + linked, created, linked, review,
                skipped, failed, status);
        log.info("批次账本回写: batchId={} created={} linked={} review={} skipped={} failed={}",
                batchId, created, linked, review, skipped, failed);
    }

    /** 批次状态（import_batches.status CHECK：PROCESSING/COMPLETED/PARTIAL_SUCCESS/FAILED）。 */
    private String deriveStatus(int created, int linked, int review, int skipped, int failed) {
        if (failed > 0 && created + linked == 0) {
            return "FAILED";
        }
        if (review > 0 || failed > 0) {
            return "PARTIAL_SUCCESS";
        }
        return "COMPLETED";
    }

    private ImportBatchRow failedRow(long ownerId, long batchId, int rowNo, long rawId, String message) {
        ImportBatchRow row = new ImportBatchRow();
        row.setId(SnowflakeId.next());
        row.setOwnerId(ownerId);
        row.setBatchId(batchId);
        row.setRowNo(rowNo);
        row.setRawId(rawId);
        row.setOutcome("FAILED");
        row.setMessage(message);
        row.setCreatedAt(OffsetDateTime.now());
        return row;
    }

    private ImportBatchRow skippedRow(long ownerId, long batchId, int rowNo, RawRecord raw, String message) {
        ImportBatchRow row = new ImportBatchRow();
        row.setId(SnowflakeId.next());
        row.setOwnerId(ownerId);
        row.setBatchId(batchId);
        row.setRowNo(rowNo);
        row.setRawId(raw.getId());
        row.setLabel(firstNonBlank(str(raw.getResultId()), raw.getProvider()));
        row.setOutcome("SKIPPED");
        row.setMessage(message);
        row.setCreatedAt(OffsetDateTime.now());
        return row;
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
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

    /** JSONB 字符串 → Map（normalized_versions.fields 以字符串形态读取）。 */
    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            return Map.of();
        }
    }
}
