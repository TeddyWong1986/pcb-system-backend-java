package com.pcb.leadintelligence.customs.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.customs.domain.TradeEnums;
import com.pcb.leadintelligence.customs.domain.TradeRecord;
import com.pcb.leadintelligence.customs.dto.TradeImportIssueDto;
import com.pcb.leadintelligence.customs.dto.TradeImportPayload;
import com.pcb.leadintelligence.customs.dto.TradeImportPreviewDto;
import com.pcb.leadintelligence.customs.dto.TradeImportResultDto;
import com.pcb.leadintelligence.customs.dto.TradeImportSampleDto;
import com.pcb.leadintelligence.customs.mapper.TradeRecordMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.persistence.IdempotencyKey;
import com.pcb.leadintelligence.platform.persistence.IdempotentWriter;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 海关交易 CSV 预检与导入（J20 / API-09.02）。
 *
 * <p>数据来源约束（DATA-SOURCE §5，Q-15）：
 * <ul>
 *   <li>原始数值、单位与币种原样保留；供应商未提供的数量/金额/重量保持 {@code null}，
 *       绝不以 0 冒充未知；</li>
 *   <li>企业关联只看 {@code importer_domain} 与公司域的精确匹配，歧义行保持未关联，
 *       由人工带证据关联；从不按进口商名字自动关联；</li>
 *   <li>供应商记录 ID（{@code record_id}）作为去重键：同 Owner 同来源 ID 只落一行，
 *       并发同一记录由数据库唯一索引兜底（{@code ON CONFLICT DO NOTHING}）；</li>
 *   <li>预检与正式导入用同一套逐行校验，导入结束把逐行结果写入批次账本。</li>
 * </ul>
 *
 * <p>幂等：{@code Idempotency-Key}（或缺省回落 body.idempotencyKey）同键同体重放返回首次结果；
 * 同键异体 409 {@code IDEMPOTENCY_CONFLICT}；并发同键 409 {@code IDEMPOTENCY_IN_PROGRESS}。
 */
@Service
public class TradeImportService {

    private static final Logger log = LoggerFactory.getLogger(TradeImportService.class);

    static final String OPERATION_ID = "customs-import";
    static final String AUDIT_ENTITY = "trade_import";
    static final String RULE_VERSION = "customs-v1";
    /** 冻结的 HS 版本说明：供应商未提供版本时如实标注映射待确认（TBD-15）。 */
    static final String HS_VERSION_AS_PROVIDED = "As provided (mapping TBD-15)";

    private static final int SAMPLE_LIMIT = 6;
    private static final Pattern FORMULA_LIKE = Pattern.compile("^[=@]|^[+\\-][^\\d\\s]");
    private static final Pattern HS_CODE = Pattern.compile("^\\d{4,10}$");
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    private final TradeRecordMapper tradeRecordMapper;
    private final CompanyMapper companyMapper;
    private final AuditEventMapper auditEventMapper;
    private final IdempotentWriter idempotentWriter;
    private final ObjectMapper objectMapper;

    public TradeImportService(TradeRecordMapper tradeRecordMapper, CompanyMapper companyMapper,
                              AuditEventMapper auditEventMapper, IdempotentWriter idempotentWriter,
                              ObjectMapper objectMapper) {
        this.tradeRecordMapper = tradeRecordMapper;
        this.companyMapper = companyMapper;
        this.auditEventMapper = auditEventMapper;
        this.idempotentWriter = idempotentWriter;
        this.objectMapper = objectMapper;
    }

    /** {@code POST /api/v1/customs/import-preview}：逐行校验，不写任何数据。 */
    @Transactional(readOnly = true)
    public TradeImportPreviewDto preview(Long ownerId, TradeImportPayload payload) {
        List<Map<String, String>> rows = requireRows(payload);
        Map<String, Company> companies = resolveCompanies(ownerId, rows);
        List<TradeImportIssueDto> invalid = new ArrayList<>();
        List<TradeImportIssueDto> warnings = new ArrayList<>();
        List<TradeImportSampleDto> samples = new ArrayList<>();
        int valid = 0;
        int linked = 0;
        int unlinked = 0;
        for (int index = 0; index < rows.size(); index++) {
            // 数据行行号从 2 起（表头占第 1 行），与预检/导入共用同一行号口径。
            int rowNumber = index + 2;
            Map<String, String> row = rows.get(index) == null ? Map.of() : rows.get(index);
            RowParse parsed = parseRow(row, payload.getSource(), companies);
            if (parsed.error != null) {
                invalid.add(new TradeImportIssueDto(rowNumber, parsed.error));
                continue;
            }
            valid++;
            if (parsed.companyId != null) {
                linked++;
            } else {
                unlinked++;
            }
            for (String warning : parsed.warnings) {
                warnings.add(new TradeImportIssueDto(rowNumber, warning));
            }
            if (samples.size() < SAMPLE_LIMIT) {
                samples.add(new TradeImportSampleDto(rowNumber, parsed.record.getImporter(),
                        parsed.record.getHsCode(), parsed.record.getShipmentDate().toString(),
                        parsed.record.getValue() == null
                                ? "Unknown"
                                : parsed.record.getValue().toPlainString() + " "
                                        + (parsed.record.getCurrency() == null ? "" : parsed.record.getCurrency()),
                        parsed.companyId == null ? "Unlinked" : "#" + parsed.companyId));
            }
        }
        return new TradeImportPreviewDto(rows.size(), valid, linked, unlinked, invalid, warnings, samples);
    }

    /**
     * {@code POST /api/v1/customs/import}：幂等批量导入。
     *
     * <p>不加 {@code @Transactional}：{@link IdempotentWriter} 需要独立的幂等认领事务，
     * 外层事务会让并发同键请求互相阻塞而不是立即得到 {@code IDEMPOTENCY_IN_PROGRESS}。
     */
    public TradeImportResultDto importRecords(AuthenticatedOwner owner, String idempotencyHeader,
                                              TradeImportPayload payload) {
        List<Map<String, String>> rows = requireRows(payload);
        Long ownerId = owner.requireOwnerId();
        String key = firstNonBlank(idempotencyHeader, payload.getIdempotencyKey());
        if (key == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("Idempotency-Key", FieldErrorItem.REQUIRED, "Idempotency-Key is required")
                    .build(), "Idempotency-Key is required");
        }
        TradeRecordMapper.BatchReplay existing = tradeRecordMapper.findBatchByIdempotencyKey(ownerId, key);
        TradeImportResultDto result = idempotentWriter.execute(
                new IdempotencyKey(ownerId, OPERATION_ID, key), "POST", "/api/v1/customs/import",
                canonical(payload), TradeImportResultDto.class,
                () -> importRows(owner, payload, rows, key));
        if (existing != null && String.valueOf(existing.id()).equals(result.getId())) {
            return result.asReplay();
        }
        return result;
    }

    // ------------------------------------------------------------------ 导入

    private TradeImportResultDto importRows(AuthenticatedOwner owner, TradeImportPayload payload,
                                            List<Map<String, String>> rows, String idempotencyKey) {
        Long ownerId = owner.requireOwnerId();
        Map<String, Company> companies = resolveCompanies(ownerId, rows);
        long batchId = IdWorker.getId();
        tradeRecordMapper.insertBatch(batchId, ownerId,
                payload.getFileName() == null || payload.getFileName().isBlank()
                        ? "customs.csv" : payload.getFileName(),
                rows.size(), RULE_VERSION, payload.getSource(), payload.getLicense(),
                owner.requireUserId(), idempotencyKey,
                payload.getDelimiter() == null || payload.getDelimiter().isBlank()
                        ? "," : payload.getDelimiter());

        int linked = 0;
        int unlinked = 0;
        int failed = 0;
        int skipped = 0;
        Instant now = Instant.now();
        OffsetDateTime importedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        for (int index = 0; index < rows.size(); index++) {
            int rowNumber = index + 2;
            Map<String, String> row = rows.get(index) == null ? Map.of() : rows.get(index);
            RowParse parsed = parseRow(row, payload.getSource(), companies);
            if (parsed.error != null) {
                failed++;
                tradeRecordMapper.insertBatchRow(IdWorker.getId(), ownerId, batchId, rowNumber,
                        label(row, rowNumber), "FAILED", parsed.error, null, toJson(row));
                continue;
            }
            TradeRecord record = parsed.record;
            record.setId(IdWorker.getId());
            record.setOwnerId(ownerId);
            record.setImportId(batchId);
            record.setImportedAt(importedAt);
            if (parsed.companyId != null) {
                record.setCompanyId(parsed.companyId);
                record.setLinkedBy(TradeEnums.LinkedBy.IMPORTER_DOMAIN.name());
                record.setLinkedAt(importedAt);
            }
            int inserted = tradeRecordMapper.insertIgnore(record);
            if (inserted == 0) {
                // 同一来源记录 ID 已存在：不新建行，也不覆盖人工关联/编辑。
                skipped++;
                tradeRecordMapper.insertBatchRow(IdWorker.getId(), ownerId, batchId, rowNumber,
                        label(row, rowNumber), "SKIPPED",
                        "Source record ID already imported; kept the existing row", parsed.companyId,
                        toJson(row));
                continue;
            }
            if (parsed.companyId != null) {
                linked++;
                tradeRecordMapper.insertBatchRow(IdWorker.getId(), ownerId, batchId, rowNumber,
                        label(row, rowNumber), "LINKED",
                        "Linked to company by importer domain", parsed.companyId, toJson(row));
            } else {
                unlinked++;
                tradeRecordMapper.insertBatchRow(IdWorker.getId(), ownerId, batchId, rowNumber,
                        label(row, rowNumber), "CREATED",
                        "Stored unlinked — link manually with evidence", null, toJson(row));
            }
        }

        int inserted = linked + unlinked;
        String status;
        if (failed == 0) {
            status = inserted == 0 ? "PARTIAL_SUCCESS" : "COMPLETED";
        } else {
            status = inserted == 0 ? "FAILED" : "PARTIAL_SUCCESS";
        }
        tradeRecordMapper.finishBatch(batchId, ownerId, inserted, status);
        audit(owner, batchId, Map.of("fileName", payload.getFileName() == null ? "" : payload.getFileName(),
                "source", payload.getSource(), "linked", linked, "unlinked", unlinked,
                "skipped", skipped, "failed", failed, "imported", inserted));
        log.info("海关交易导入完成 owner={} batch={} total={} linked={} unlinked={} skipped={} failed={} status={}",
                ownerId, batchId, rows.size(), linked, unlinked, skipped, failed, status);
        return new TradeImportResultDto(String.valueOf(batchId), status, linked, unlinked, failed,
                Boolean.FALSE);
    }

    // ------------------------------------------------------------------ 行解析

    /** 单行解析结果：{@code error} 非空表示拒绝原因；否则 {@code record} 可落库。 */
    private static final class RowParse {
        private String error;
        private TradeRecord record;
        private Long companyId;
        private final List<String> warnings = new ArrayList<>();
    }

    private RowParse parseRow(Map<String, String> row, String source, Map<String, Company> companies) {
        RowParse result = new RowParse();
        for (Map.Entry<String, String> entry : row.entrySet()) {
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (!value.isEmpty() && FORMULA_LIKE.matcher(value).find()) {
                result.error = "Formula-like value in “" + entry.getKey() + "”";
                return result;
            }
        }
        String importer = clean(row.get("importer"));
        if (importer == null) {
            result.error = "Importer missing";
            return result;
        }
        String hsCode = clean(row.get("hs_code"));
        String normalizedHs = hsCode == null ? "" : hsCode.replaceAll("[\\s.]", "");
        if (!HS_CODE.matcher(normalizedHs).matches()) {
            result.error = "HS code “" + (hsCode == null ? "" : hsCode) + "” must be 4–10 digits";
            return result;
        }
        String rawDate = clean(row.get("shipment_date"));
        LocalDate shipmentDate;
        try {
            shipmentDate = rawDate == null ? null : LocalDate.parse(rawDate);
        } catch (DateTimeParseException ex) {
            result.error = "Shipment date “" + (rawDate == null ? "" : rawDate) + "” must be YYYY-MM-DD";
            return result;
        }
        if (shipmentDate == null) {
            result.error = "Shipment date “” must be YYYY-MM-DD";
            return result;
        }
        BigDecimal quantity;
        BigDecimal value;
        BigDecimal weight;
        try {
            quantity = number(row.get("quantity"));
            value = number(row.get("trade_value"));
            weight = number(row.get("weight"));
        } catch (NumberFormatException ex) {
            result.error = ex.getMessage();
            return result;
        }
        String currency = clean(row.get("currency"));
        currency = currency == null ? null : currency.toUpperCase(Locale.ROOT);
        if (value != null && currency == null) {
            result.error = "Currency is required when trade_value is given (no default currency)";
            return result;
        }
        if (currency != null && !CURRENCY.matcher(currency).matches()) {
            result.error = "Currency “" + currency + "” must be a 3-letter code";
            return result;
        }
        String domain = normalizeDomain(clean(row.get("importer_domain")));
        Company company = domain == null ? null : companies.get(domain);
        if (company != null) {
            result.companyId = company.getId();
        }

        TradeRecord record = new TradeRecord();
        record.setImporter(truncate(importer, 255));
        record.setImporterDomain(truncate(domain, 255));
        record.setExporter(truncate(clean(row.get("exporter")), 255));
        record.setHsCode(normalizedHs);
        record.setHsVersion(HS_VERSION_AS_PROVIDED);
        record.setDescription(clean(row.get("product_description")));
        record.setPcbRelevance(TradeEnums.PcbRelevance.of(normalizedHs).name());
        record.setShipmentDate(shipmentDate);
        record.setQuantity(quantity);
        record.setQuantityUnit(truncate(clean(row.get("quantity_unit")), 32));
        record.setWeight(weight);
        record.setWeightUnit(truncate(clean(row.get("weight_unit")), 32));
        record.setValue(value);
        record.setCurrency(currency);
        record.setOriginCountry(truncate(upper(clean(row.get("origin_country"))), 64));
        record.setDestinationCountry(truncate(upper(clean(row.get("destination_country"))), 64));
        record.setProvider(truncate(source, 64));
        record.setSourceRecordId(truncate(clean(row.get("record_id")), 128));
        result.record = record;

        if (quantity != null && record.getQuantityUnit() == null) {
            result.warnings.add("Quantity without unit — kept, but not aggregated");
        }
        if (!TradeEnums.PcbRelevance.PCB_HS.name().equals(record.getPcbRelevance())) {
            result.warnings.add("HS " + normalizedHs + " is not a PCB code — not counted as PCB evidence");
        }
        return result;
    }

    /**
     * 数值解析：空白 = 未提供（null）；负数/非数字 = 拒绝。
     *
     * <p>返回 {@code null} 与 0 是两件事——供应商没给数量时保留未知，不写 0。
     */
    private BigDecimal number(String raw) {
        String text = clean(raw);
        if (text == null) {
            return null;
        }
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(text.replace(",", ""));
        } catch (NumberFormatException ex) {
            throw new NumberFormatException("quantity / trade_value / weight must be a number");
        }
        if (parsed.signum() < 0) {
            throw new NumberFormatException("quantity / trade_value / weight must be a number");
        }
        return parsed;
    }

    // ------------------------------------------------------------------ 公共

    private List<Map<String, String>> requireRows(TradeImportPayload payload) {
        List<Map<String, String>> rows = payload == null ? List.of() : payload.getRows();
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorKey.MALFORMED_REQUEST, "No data rows");
        }
        return rows;
    }

    /** 一次性解析本批所有域名 → 公司（禁 N+1：整批一条 SELECT）。 */
    private Map<String, Company> resolveCompanies(Long ownerId, List<Map<String, String>> rows) {
        Set<String> domains = new LinkedHashSet<>();
        for (Map<String, String> row : rows) {
            if (row == null) {
                continue;
            }
            String domain = normalizeDomain(clean(row.get("importer_domain")));
            if (domain != null) {
                domains.add(domain);
            }
        }
        Map<String, Company> resolved = new LinkedHashMap<>();
        if (domains.isEmpty()) {
            return resolved;
        }
        for (Company company : companyMapper.findByDomains(ownerId, new ArrayList<>(domains))) {
            if (company.getDomain() != null) {
                resolved.putIfAbsent(company.getDomain(), company);
            }
        }
        return resolved;
    }

    /** 域名归一化：去协议、去 www.、去路径、小写——与公司域存储口径一致。 */
    static String normalizeDomain(String raw) {
        if (raw == null) {
            return null;
        }
        String domain = raw.trim().toLowerCase(Locale.ROOT)
                .replaceFirst("^https?://", "")
                .replaceFirst("^www\\.", "");
        int slash = domain.indexOf('/');
        if (slash >= 0) {
            domain = domain.substring(0, slash);
        }
        return domain.isBlank() ? null : domain;
    }

    private void audit(AuthenticatedOwner owner, long batchId, Map<String, Object> detail) {
        auditEventMapper.insert(IdWorker.getId(), owner.requireOwnerId(), AUDIT_ENTITY, batchId,
                "trade.imported", owner.requireUserId(), null, null, toJson(detail), Instant.now());
    }

    private String canonical(TradeImportPayload payload) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("fileName", payload.getFileName());
        canonical.put("source", payload.getSource());
        canonical.put("license", payload.getLicense());
        canonical.put("delimiter", payload.getDelimiter());
        canonical.put("rows", payload.getRows());
        return toJson(canonical);
    }

    private String toJson(Object value) {
        try {
            return value == null ? null : objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize customs import payload", ex);
        }
    }

    private static String label(Map<String, String> row, int rowNumber) {
        String importer = clean(row.get("importer"));
        return truncate(importer == null ? "row " + rowNumber : importer, 255);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String upper(String value) {
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.trim();
        }
        if (second != null && !second.isBlank()) {
            return second.trim();
        }
        return null;
    }
}
