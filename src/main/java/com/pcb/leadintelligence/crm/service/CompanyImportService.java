package com.pcb.leadintelligence.crm.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.domain.CompanySource;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportBatch;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportPayload;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportPreview;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.ImportIssue;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.ImportPreviewCounts;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.ImportPreviewSample;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.datacenter.mapper.DuplicateReviewCaseMapper;
import com.pcb.leadintelligence.datacenter.mapper.ImportBatchRowMapper;
import com.pcb.leadintelligence.datacenter.normalize.NormalizationRules;
import com.pcb.leadintelligence.datacenter.util.SnowflakeId;
import com.pcb.leadintelligence.leadgen.domain.ImportBatch;
import com.pcb.leadintelligence.leadgen.mapper.ImportBatchMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.persistence.IdempotencyKey;
import com.pcb.leadintelligence.platform.persistence.IdempotentWriter;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 公司 CSV 导入（API-08.04 数据中心入口）：预检 + 幂等批量导入。
 *
 * <p>与 J12 统一导入管道（{@code ImportPipelineService}）同一套判定顺序与结果口径：
 * <ol>
 *   <li>域名命中已有公司 → <b>link</b>（只补来源记录，不新建、不改公司字段）；</li>
 *   <li>归一化名称命中已有公司 → <b>review</b>（建 {@code duplicate_review_cases} 疑似重复案件，不自动关联）；</li>
 *   <li>都没有 → <b>create</b>（新建公司 + 来源记录）；</li>
 * </ol>
 * 非法行（缺公司名/缺国家码/国家码非法/公式样值）逐行报告，绝不静默丢弃。
 *
 * <p>账本复用 {@code import_batches} / {@code import_batch_rows}（type=CSV，entity=Companies），
 * 因此导入历史页与批次详情页能直接查回逐行结果。原始记录（raw_data）不参与——
 * CSV 行没有采集任务，凭空造原始记录会破坏「原始记录可追溯」的前提。
 *
 * <p>幂等：{@code Idempotency-Key} 头缺省回落 {@code body.idempotencyKey}；同键同体重放首次结果，
 * 同键异体 409，并发同键 409（由 {@link IdempotentWriter} 提供）。
 */
@Service
public class CompanyImportService {

    private static final Logger log = LoggerFactory.getLogger(CompanyImportService.class);

    /** 与 J12 导入管道同一规则版本（同一批数据在两条入口得到同一套判定口径）。 */
    static final String RULE_VERSION = "j12-normalize-rules";
    static final String OPERATION_ID = "companies.batch-import";
    static final String PATH = "/api/v1/companies/batch-import";
    static final String AUDIT_ENTITY = "company_import";
    static final String ENTITY_LABEL = "Companies";

    /** 单次导入上限：超过说明在做全表迁移，应分批。 */
    private static final int MAX_ROWS = 5000;
    private static final int SAMPLE_LIMIT = 5;

    /** 公式样值（CSV 注入）：与联系人导入同一口径。 */
    private static final Pattern FORMULA_LIKE = Pattern.compile("^[=@]|^[+\\-][^\\d\\s]");
    private static final Pattern COUNTRY_CODE = Pattern.compile("^[A-Z]{2}$");

    /** 模板列（前端 IMPORT_COLUMNS 同口径）。 */
    private static final Set<String> KNOWN_COLUMNS = Set.of(
            "company_name", "website", "country_code", "email", "phone", "industry", "company_type");
    /** 列别名（前端 IMPORT_ALIASES 同口径）。 */
    private static final Map<String, String> ALIASES = Map.of(
            "country", "country_code",
            "name", "company_name",
            "company", "company_name",
            "url", "website",
            "domain", "website",
            "type", "company_type");

    private final CompanyMapper companyMapper;
    private final CompanySourceMapper companySourceMapper;
    private final AuditEventMapper auditEventMapper;
    private final ImportBatchMapper importBatchMapper;
    private final ImportBatchRowMapper batchRowMapper;
    private final DuplicateReviewCaseMapper caseMapper;
    private final NormalizationRules normalizationRules;
    private final IdempotentWriter idempotentWriter;
    private final ObjectMapper objectMapper;

    public CompanyImportService(CompanyMapper companyMapper,
                                CompanySourceMapper companySourceMapper,
                                AuditEventMapper auditEventMapper,
                                ImportBatchMapper importBatchMapper,
                                ImportBatchRowMapper batchRowMapper,
                                DuplicateReviewCaseMapper caseMapper,
                                NormalizationRules normalizationRules,
                                IdempotentWriter idempotentWriter,
                                ObjectMapper objectMapper) {
        this.companyMapper = companyMapper;
        this.companySourceMapper = companySourceMapper;
        this.auditEventMapper = auditEventMapper;
        this.importBatchMapper = importBatchMapper;
        this.batchRowMapper = batchRowMapper;
        this.caseMapper = caseMapper;
        this.normalizationRules = normalizationRules;
        this.idempotentWriter = idempotentWriter;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 预检

    /** {@code POST /api/v1/companies/import-preview}：逐行判定，不写任何数据。 */
    @Transactional(readOnly = true)
    public CompanyImportPreview preview(long ownerId, CompanyImportPayload payload) {
        List<Map<String, String>> rows = requireRows(payload);
        List<ImportIssue> invalid = new ArrayList<>();
        List<ImportIssue> warnings = new ArrayList<>();
        List<ImportPreviewSample> samples = new ArrayList<>();
        int create = 0;
        int link = 0;
        int review = 0;
        for (int index = 0; index < rows.size(); index++) {
            int rowNumber = rowNumber(index);
            RowPlan plan = plan(ownerId, rows.get(index));
            if (plan.error != null) {
                invalid.add(new ImportIssue(rowNumber, plan.error));
                continue;
            }
            switch (plan.outcome) {
                case "link" -> link++;
                case "review" -> review++;
                default -> create++;
            }
            if (samples.size() < SAMPLE_LIMIT) {
                samples.add(new ImportPreviewSample(rowNumber, plan.companyName, plan.countryCode,
                        plan.domain, plan.outcome, plan.matchLabel));
            }
        }
        List<String> unknownColumns = unknownColumns(payload.headers(), rows);
        for (String column : unknownColumns) {
            warnings.add(new ImportIssue(1, "Unknown column \"" + column + "\" — ignored"));
        }
        if (rows.isEmpty()) {
            warnings.add(new ImportIssue(1, "No data rows were submitted"));
        }
        return new CompanyImportPreview(rows.size(),
                new ImportPreviewCounts(create, link, review, invalid.size()),
                invalid, warnings, samples, RULE_VERSION,
                payload.fileName(), payload.delimiter(), unknownColumns);
    }

    // ------------------------------------------------------------------ 导入

    /**
     * {@code POST /api/v1/companies/batch-import}：幂等批量导入（HTTP 201）。
     *
     * <p>不加 {@code @Transactional}：{@link IdempotentWriter} 需要自己开业务事务，
     * 外层事务会让并发同键请求互相阻塞而不是立刻得到 {@code IDEMPOTENCY_IN_PROGRESS}。
     */
    public CompanyImportBatch batchImport(AuthenticatedOwner owner, String idempotencyHeader,
                                          CompanyImportPayload payload) {
        requireRows(payload);
        String key = firstNonBlank(idempotencyHeader, payload.idempotencyKey());
        if (key == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("Idempotency-Key", FieldErrorItem.REQUIRED, "Idempotency-Key is required")
                    .build(), "Idempotency-Key is required");
        }
        long ownerId = owner.requireOwnerId();
        ImportBatch existing = importBatchMapper.findByIdempotencyKey(ownerId, key);
        CompanyImportBatch result = idempotentWriter.execute(
                new IdempotencyKey(ownerId, OPERATION_ID, key), "POST", PATH, canonical(payload),
                CompanyImportBatch.class, () -> importRows(owner, payload, key));
        if (existing != null && String.valueOf(existing.getId()).equals(String.valueOf(result.id()))) {
            return new CompanyImportBatch(result.id(), result.type(), result.label(), result.total(),
                    result.imported(), result.created(), result.linked(), result.review(), result.skipped(),
                    result.failed(), result.status(), result.ruleVersion(), result.fileName(),
                    result.entity(), result.source(), result.license(), result.delimiter(),
                    result.createdAt(), result.finishedAt(), true);
        }
        return result;
    }

    /** 实际导入：逐行判定 → 落公司/来源/复核案件 → 写行级账本 → 回写批次汇总。 */
    private CompanyImportBatch importRows(AuthenticatedOwner owner, CompanyImportPayload payload,
                                          String idempotencyKey) {
        long ownerId = owner.requireOwnerId();
        List<Map<String, String>> rows = payload.rows();
        long batchId = IdWorker.getId();
        String fileName = firstNonBlank(payload.fileName(), "companies.csv");
        String delimiter = firstNonBlank(payload.delimiter(), ",");
        importBatchMapper.insertCompanyImportBatch(batchId, ownerId, fileName, rows.size(), RULE_VERSION,
                payload.source(), payload.license(), delimiter, owner.requireUserId(), idempotencyKey);

        int created = 0;
        int linked = 0;
        int review = 0;
        int failed = 0;
        OffsetDateTime now = OffsetDateTime.now();
        for (int index = 0; index < rows.size(); index++) {
            int rowNumber = rowNumber(index);
            Map<String, String> row = rows.get(index) == null ? Map.of() : rows.get(index);
            RowPlan plan = plan(ownerId, row);
            if (plan.error != null) {
                failed++;
                writeRow(ownerId, batchId, rowNumber, plan, "FAILED", plan.error, null, null, row);
                continue;
            }
            switch (plan.outcome) {
                case "link" -> {
                    recordSource(ownerId, plan.matchCompanyId, plan, payload, batchId);
                    linked++;
                    writeRow(ownerId, batchId, rowNumber, plan, "LINKED",
                            "Domain matched an existing company — linked, no new company created",
                            plan.matchCompanyId, null, row);
                }
                case "review" -> {
                    long caseId = createReviewCase(ownerId, plan);
                    review++;
                    writeRow(ownerId, batchId, rowNumber, plan, "REVIEW",
                            "Normalized name matched an existing company — sent to duplicate review",
                            plan.matchCompanyId, caseId, row);
                }
                default -> {
                    long companyId = createCompany(owner, plan, payload, batchId);
                    created++;
                    writeRow(ownerId, batchId, rowNumber, plan, "CREATED", "Created company",
                            companyId, null, row);
                }
            }
        }
        int imported = created + linked + review;
        String status = failed == 0 ? "COMPLETED" : (imported == 0 ? "FAILED" : "PARTIAL_SUCCESS");
        importBatchMapper.finishBatchStats(batchId, ownerId, imported, created, linked, review, 0, failed, status);
        auditCompanyImport(owner, batchId, Map.of("fileName", fileName, "source",
                payload.source() == null ? "" : payload.source(), "created", created, "linked", linked,
                "review", review, "failed", failed, "total", rows.size()));
        log.info("公司 CSV 导入完成 owner={} batch={} total={} created={} linked={} review={} failed={} status={}",
                ownerId, batchId, rows.size(), created, linked, review, failed, status);
        return new CompanyImportBatch(batchId, "CSV", fileName, rows.size(), imported, created, linked,
                review, 0, failed, status, RULE_VERSION, fileName, ENTITY_LABEL, payload.source(),
                payload.license(), delimiter, now, OffsetDateTime.now(), false);
    }

    // ------------------------------------------------------------------ 逐行判定

    /** 单行判定结果：{@code error} 非空即非法行；否则 outcome ∈ create/link/review。 */
    private static final class RowPlan {
        private String error;
        private String outcome;
        private String companyName;
        private String countryCode;
        private String domain;
        private String website;
        private String email;
        private String phone;
        private String industry;
        private String companyType;
        private String sourceLabel;
        private Long matchCompanyId;
        private String matchLabel;
    }

    /**
     * 逐行判定（预检与导入共用，避免两处口径漂移）。
     *
     * <p>名称不做激进归一（去空格/去后缀会让结果无法与 CRM 的 {@code normalized_name}
     * 对应），只用 trim + 小写与 {@code CompanyService} 的入库口径一致。
     */
    private RowPlan plan(long ownerId, Map<String, String> row) {
        RowPlan plan = new RowPlan();
        if (row == null || row.isEmpty()) {
            plan.error = "Empty row";
            return plan;
        }
        for (Map.Entry<String, String> entry : row.entrySet()) {
            String value = trimToNull(entry.getValue());
            if (value != null && FORMULA_LIKE.matcher(value).find()) {
                plan.error = "Formula-like value in column \"" + entry.getKey() + "\"";
                return plan;
            }
        }
        Map<String, String> cells = aliased(row);
        String companyName = trimToNull(cells.get("company_name"));
        String countryCode = upper(trimToNull(cells.get("country_code")));
        String website = trimToNull(cells.get("website"));
        if (companyName == null) {
            plan.error = "company_name is required";
            return plan;
        }
        if (countryCode == null) {
            plan.error = "country_code is required";
            return plan;
        }
        if (!COUNTRY_CODE.matcher(countryCode).matches()) {
            plan.error = "Unrecognized country \"" + countryCode + "\" (expected a 2-letter ISO code)";
            return plan;
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("companyName", companyName);
        raw.put("website", website);
        raw.put("domain", website);
        raw.put("email", trimToNull(cells.get("email")));
        raw.put("phone", trimToNull(cells.get("phone")));
        raw.put("countryCode", countryCode);
        raw.put("companyType", trimToNull(cells.get("company_type")));
        NormalizationRules.NormalizedFields fields = normalizationRules.normalizeFields(raw);

        plan.companyName = companyName;
        plan.countryCode = countryCode;
        plan.website = website;
        plan.domain = normalizeDomain(fields.domain());
        plan.email = blankToNull(fields.email());
        plan.phone = blankToNull(fields.phone());
        plan.industry = trimToNull(cells.get("industry"));
        plan.companyType = blankToNull(fields.companyType());

        Long domainHolder = plan.domain == null ? null
                : companyMapper.findDomainHolder(ownerId, plan.domain, null);
        if (domainHolder != null) {
            plan.outcome = "link";
            plan.matchCompanyId = domainHolder;
            plan.matchLabel = "domain:" + plan.domain;
            return plan;
        }
        Long nameHolder = companyMapper.findNormalizedNameHolder(ownerId,
                plan.companyName.trim().toLowerCase(Locale.ROOT));
        if (nameHolder != null) {
            plan.outcome = "review";
            plan.matchCompanyId = nameHolder;
            plan.matchLabel = "normalizedName";
            return plan;
        }
        plan.outcome = "create";
        return plan;
    }

    // ------------------------------------------------------------------ 落库

    /** 新建公司 + 来源记录 + 创建审计（字段口径与 CompanyService.create 一致）。 */
    private long createCompany(AuthenticatedOwner owner, RowPlan plan, CompanyImportPayload payload,
                               long batchId) {
        long ownerId = owner.requireOwnerId();
        Company company = new Company();
        company.setOwnerId(ownerId);
        company.setCompanyName(plan.companyName.trim());
        company.setNormalizedName(plan.companyName.trim().toLowerCase(Locale.ROOT));
        company.setWebsite(plan.website);
        company.setDomain(plan.domain);
        company.setCountryCode(plan.countryCode);
        company.setIndustry(plan.industry);
        company.setCompanyType(plan.companyType);
        company.setEmail(plan.email);
        company.setCurrency("USD");
        company.setLeadScore(0);
        company.setLeadGrade(null);
        company.setLeadStatus("NEW");
        company.setSource("CSV_IMPORT");
        company.setSourceLabel(sourceNote(payload));
        company.setVersion(1L);
        company.setState("active");
        companyMapper.insert(company);
        long companyId = company.getId();
        recordSource(ownerId, companyId, plan, payload, batchId);
        auditEventMapper.insert(IdWorker.getId(), ownerId, "company", companyId, "company.created",
                owner.requireUserId(), currentRequestId(), null, toJson(company), Instant.now());
        return companyId;
    }

    /** 来源记录：每次导入都留一条可追溯来源（许可依据/来源描述/批次号）。 */
    private void recordSource(long ownerId, long companyId, RowPlan plan, CompanyImportPayload payload,
                              long batchId) {
        CompanySource source = new CompanySource();
        source.setId(IdWorker.getId());
        source.setOwnerId(ownerId);
        source.setCompanyId(companyId);
        source.setSourceType("CSV_IMPORT");
        source.setSourceLabel(sourceNote(payload));
        source.setSourceUrl(plan.website);
        source.setCollectedAt(Instant.now());
        source.setLicenseBasis(payload.license());
        source.setLink(PATH);
        source.setImportId(String.valueOf(batchId));
        source.setStatus("ACTIVE");
        companySourceMapper.insert(source);
    }

    /** 疑似重复案件（INCOMING）：a=已有公司快照，b=本行数据；不自动关联。 */
    private long createReviewCase(long ownerId, RowPlan plan) {
        long caseId = SnowflakeId.next();
        Company existing = plan.matchCompanyId == null ? null
                : companyMapper.findById(ownerId, plan.matchCompanyId);
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("kind", "COMPANY");
        a.put("id", plan.matchCompanyId);
        a.put("companyName", existing == null ? null : existing.getCompanyName());
        a.put("domain", existing == null ? null : existing.getDomain());
        a.put("website", existing == null ? null : existing.getWebsite());
        a.put("countryCode", existing == null ? null : existing.getCountryCode());
        a.put("email", existing == null ? null : existing.getEmail());
        a.put("industry", existing == null ? null : existing.getIndustry());
        a.put("companyType", existing == null ? null : existing.getCompanyType());
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("kind", "INCOMING");
        b.put("companyName", plan.companyName);
        b.put("domain", plan.domain);
        b.put("website", plan.website);
        b.put("countryCode", plan.countryCode);
        b.put("email", plan.email);
        b.put("phone", plan.phone);
        b.put("industry", plan.industry);
        b.put("companyType", plan.companyType);
        List<Map<String, Object>> evidence = List.of(Map.of(
                "rule", "normalizedName",
                "level", "strong",
                "label", "Normalized name matches an existing company",
                "a", String.valueOf(existing == null ? "" : existing.getCompanyName()),
                "b", plan.companyName));
        caseMapper.insertCase(caseId, ownerId, "INCOMING", "OPEN", 85, "High", toJson(evidence),
                toJson(a), toJson(b), plan.matchCompanyId, null, null, OffsetDateTime.now());
        return caseId;
    }

    /** 行级账本（结果能从批次页查回）。 */
    private void writeRow(long ownerId, long batchId, int rowNumber, RowPlan plan, String outcome,
                          String message, Long companyId, Long caseId, Map<String, String> row) {
        batchRowMapper.insert(SnowflakeId.next(), ownerId, batchId, rowNumber, null,
                label(plan, rowNumber), outcome, message, companyId, caseId, toJson(row),
                OffsetDateTime.now());
    }

    // ------------------------------------------------------------------ 公共

    private List<Map<String, String>> requireRows(CompanyImportPayload payload) {
        if (payload == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fileName", FieldErrorItem.REQUIRED, "fileName is required")
                    .build(), "fileName is required");
        }
        if (trimToNull(payload.fileName()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fileName", FieldErrorItem.REQUIRED, "fileName is required")
                    .build(), "fileName is required");
        }
        if (trimToNull(payload.source()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("source", FieldErrorItem.REQUIRED, "source is required")
                    .build(), "source is required");
        }
        if (trimToNull(payload.license()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("license", FieldErrorItem.REQUIRED, "license is required")
                    .build(), "license is required");
        }
        List<Map<String, String>> rows = payload.rows() == null ? List.of() : payload.rows();
        if (rows.size() > MAX_ROWS) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("rows", FieldErrorItem.OUT_OF_RANGE,
                            "rows must not exceed " + MAX_ROWS + " per request").build(),
                    "rows must not exceed " + MAX_ROWS + " per request");
        }
        return rows;
    }

    /** 数据行行号从 2 起（表头占第 1 行）。 */
    private static int rowNumber(int index) {
        return index + 2;
    }

    /** 列别名归一（只保留非空值，避免别名与原列同名时互相覆盖成 null）。 */
    private static Map<String, String> aliased(Map<String, String> row) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : row.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim().toLowerCase(Locale.ROOT);
            String target = ALIASES.getOrDefault(key, key);
            String value = trimToNull(entry.getValue());
            if (value != null) {
                out.put(target, value);
            }
        }
        return out;
    }

    /** 未识别的列（模板列与别名之外的列）。 */
    private static List<String> unknownColumns(List<String> headers, List<Map<String, String>> rows) {
        List<String> candidates = new ArrayList<>();
        if (headers != null) {
            candidates.addAll(headers);
        } else {
            for (Map<String, String> row : rows) {
                if (row != null) {
                    candidates.addAll(row.keySet());
                }
            }
        }
        List<String> unknown = new ArrayList<>();
        for (String column : candidates) {
            String key = column == null ? "" : column.trim().toLowerCase(Locale.ROOT);
            if (!key.isEmpty() && !KNOWN_COLUMNS.contains(key) && !ALIASES.containsKey(key)
                    && !unknown.contains(column)) {
                unknown.add(column);
            }
        }
        return unknown;
    }

    private static String label(RowPlan plan, int rowNumber) {
        String name = plan.companyName == null ? "row " + rowNumber : plan.companyName;
        return name.length() <= 255 ? name : name.substring(0, 255);
    }

    /** 来源出处（DATA-SOURCE §10：事实必须有出处）。 */
    private static String sourceNote(CompanyImportPayload payload) {
        String license = trimToNull(payload.license());
        String source = trimToNull(payload.source());
        if (source == null) {
            return license;
        }
        return license == null ? source : source + " · " + license;
    }

    private void auditCompanyImport(AuthenticatedOwner owner, long batchId, Map<String, Object> detail) {
        auditEventMapper.insert(IdWorker.getId(), owner.requireOwnerId(), AUDIT_ENTITY, batchId,
                "company.imported", owner.requireUserId(), currentRequestId(), null, toJson(detail),
                Instant.now());
    }

    /** 请求体规范化：字段顺序稳定，避免等价请求因键序不同被判成异体。 */
    private String canonical(CompanyImportPayload payload) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("fileName", payload.fileName());
        canonical.put("source", payload.source());
        canonical.put("license", payload.license());
        canonical.put("delimiter", payload.delimiter());
        canonical.put("rows", payload.rows());
        return toJson(canonical);
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize company import payload", ex);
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

    /** 域名归一（与 TradeImportService.normalizeDomain 一致）：去协议/去 www./去路径/小写。 */
    static String normalizeDomain(String raw) {
        String value = trimToNull(raw);
        if (value == null) {
            return null;
        }
        String domain = value.toLowerCase(Locale.ROOT)
                .replaceFirst("^https?://", "")
                .replaceFirst("^www\\.", "");
        int slash = domain.indexOf('/');
        if (slash >= 0) {
            domain = domain.substring(0, slash);
        }
        return domain.isBlank() ? null : domain;
    }

    private static String firstNonBlank(String first, String second) {
        String trimmed = trimToNull(first);
        return trimmed != null ? trimmed : trimToNull(second);
    }

    private static String blankToNull(String value) {
        return trimToNull(value);
    }

    private static String upper(String value) {
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
