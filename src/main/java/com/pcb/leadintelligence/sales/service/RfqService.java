package com.pcb.leadintelligence.sales.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.dto.CompanyRowDto;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.SortWhitelist;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.dto.SalesPayloads;
import com.pcb.leadintelligence.sales.mapper.OpportunityMapper;
import com.pcb.leadintelligence.sales.mapper.RfqMapper;
import com.pcb.leadintelligence.sales.mapper.SalesInboxMapper;
import com.pcb.leadintelligence.sales.support.OpportunityWriter;
import com.pcb.leadintelligence.sales.support.RfqTextExtractor;
import com.pcb.leadintelligence.sales.support.SalesEvents;
import com.pcb.leadintelligence.sales.support.SalesLookups;
import com.pcb.leadintelligence.sales.support.SalesSupport;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * RFQ 服务（API-16.02，PRD Sales）。
 *
 * <p>本类承担 J22 的两条硬规则：
 * <ol>
 *   <li><b>来源去重</b>：一封入站邮件只能建一张 RFQ。应用层先查（给出 {@code 409} 并附带
 *       已存在的编号），数据库部分唯一索引兜底并发；捕获唯一冲突后回查一次再报同样的错，
 *       保证两次重复请求得到可预期的同一结果（{@code Q-25}）。</li>
 *   <li><b>归属</b>：RFQ 必须挂在本 Owner 的未归档公司上；联系人必须属于该公司；
 *       关联商机必须属于同一公司。任一不满足都是 4xx，不做静默改挂。</li>
 * </ol>
 *
 * <p>状态迁移有明确矩阵（见 {@code SalesSupport}）：终态没有出口，非法迁移返回
 * {@code 409 STATE_CONFLICT}；关闭（LOST/CANCELLED）必须写 ≥3 字原因。
 */
@Service
public class RfqService {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "id", "r.code",
            "product", "r.product",
            "quantity", "r.quantity",
            "status", "r.status",
            "receivedAt", "r.received_at",
            "company", "c.company_name");

    private static final Set<String> STAGES_BEFORE_RFQ =
            Set.of("NEW_LEAD", "CONTACTED", "REPLIED", "QUALIFIED");

    private final RfqMapper mapper;
    private final OpportunityMapper opportunityMapper;
    private final OpportunityWriter opportunityWriter;
    private final SalesEvents events;
    private final SalesLookups lookups;
    private final SalesInboxMapper inboxMapper;
    private final QuotationService quotationService;
    private final ObjectMapper objectMapper;

    public RfqService(RfqMapper mapper, OpportunityMapper opportunityMapper,
                      OpportunityWriter opportunityWriter, SalesEvents events, SalesLookups lookups,
                      SalesInboxMapper inboxMapper, QuotationService quotationService,
                      ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.opportunityMapper = opportunityMapper;
        this.opportunityWriter = opportunityWriter;
        this.events = events;
        this.lookups = lookups;
        this.inboxMapper = inboxMapper;
        this.quotationService = quotationService;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 列表

    @Transactional(readOnly = true)
    public SalesDtos.RfqPage page(AuthenticatedOwner owner, PageRequest page, String keyword,
                                  String status, String companyId) {
        long ownerId = owner.requireOwnerId();
        String statusFilter = status == null || status.isBlank() ? null : status.trim();
        if (statusFilter != null && !SalesSupport.RFQ_STATUSES.contains(statusFilter)) {
            throw new BusinessException(ErrorKey.UNSUPPORTED_FILTER,
                    "Unsupported status filter: " + status,
                    ErrorDetails.of(ErrorKey.UNSUPPORTED_FILTER.name(),
                            List.of(new FieldErrorItem("status", FieldErrorItem.UNSUPPORTED_FILTER,
                                    "allowed values are " + String.join(",", SalesSupport.RFQ_STATUSES)))));
        }
        Long companyFilter = companyId == null || companyId.isBlank()
                ? null : SalesLookups.parseId(companyId, "companyId");
        String keywordFilter = SalesSupport.trimToNull(keyword);
        String orderBy = SalesSupport.orderBy(page.sort(), SORT_COLUMNS, "r.code");

        List<RfqMapper.Row> rows = mapper.page(ownerId, keywordFilter, statusFilter, companyFilter,
                orderBy, page.size(), page.offset());
        Map<String, List<String>> quotes = quoteCodes(ownerId, rows);

        List<SalesDtos.RfqView> records = rows.stream()
                .map(row -> toView(row, quotes.getOrDefault(row.code(), List.of())))
                .toList();

        // 页签计数按 mock 口径：全量（不受关键字/公司筛选影响），只有状态迁移会改变它们。
        Map<String, Long> byStatus = new LinkedHashMap<>();
        long total = 0L;
        for (String key : SalesSupport.RFQ_STATUSES) {
            byStatus.put(key, 0L);
        }
        for (RfqMapper.StatusCountRow row : mapper.statusCounts(ownerId, null, null)) {
            byStatus.put(row.status(), row.cnt());
            total += row.cnt();
        }
        SalesDtos.RfqStats stats = new SalesDtos.RfqStats(total,
                byStatus.getOrDefault("NEW", 0L), byStatus.getOrDefault("REVIEWING", 0L),
                byStatus.getOrDefault("QUOTED", 0L), byStatus.getOrDefault("WON", 0L),
                byStatus.getOrDefault("LOST", 0L), byStatus.getOrDefault("CANCELLED", 0L));
        Map<String, Long> statsMap = new LinkedHashMap<>(stats.asMap());
        return new SalesDtos.RfqPage(records, total, page.page(), page.size(), statsMap,
                SalesSupport.RFQ_STATUSES);
    }

    // ------------------------------------------------------------------ 详情

    @Transactional(readOnly = true)
    public SalesDtos.RfqDetail detail(AuthenticatedOwner owner, String code) {
        long ownerId = owner.requireOwnerId();
        RfqMapper.Row row = require(ownerId, code);
        return new SalesDtos.RfqDetail(row.code(), text(row.companyId()), text(row.contactId()),
                row.opportunityCode(), row.product(), specOf(row.spec()), specText(row.spec()),
                row.quantity() == null ? 0 : row.quantity(), SalesSupport.dateText(row.deliveryDate()),
                row.status(), SalesSupport.epochMillis(row.receivedAt()),
                row.sourceEmailId(), row.note(), row.companyName(), row.contactName(),
                row.opportunityName(), quoteCodes(ownerId, List.of(row)).getOrDefault(code, List.of()),
                events.history(ownerId, SalesEvents.RFQ, row.id()),
                quotationService.listByRfq(ownerId, code));
    }

    /** 商机抽屉用：该商机下的 RFQ 列表。 */
    @Transactional(readOnly = true)
    public List<SalesDtos.RfqView> listByOpportunity(long ownerId, String opportunityCode) {
        List<RfqMapper.Row> rows = mapper.findByOpportunityCode(ownerId, opportunityCode);
        Map<String, List<String>> quotes = quoteCodes(ownerId, rows);
        return rows.stream().map(row -> toView(row, quotes.getOrDefault(row.code(), List.of())))
                .toList();
    }

    // ------------------------------------------------------------------ 从邮件预填

    @Transactional(readOnly = true)
    public SalesDtos.RfqPrefill prefill(AuthenticatedOwner owner, String fromEmail) {
        long ownerId = owner.requireOwnerId();
        long emailId = SalesLookups.parseId(fromEmail, "fromEmail");
        SalesInboxMapper.InboxRow email = inboxMapper.find(ownerId, emailId);
        if (email == null) {
            throw BusinessException.notFound("Email #" + emailId + " not found.");
        }
        if (email.direction() != null && !"INBOUND".equals(email.direction())) {
            SalesSupport.invalid("fromEmail", FieldErrorItem.INVALID_VALUE,
                    "Only inbound emails can prefill an RFQ");
        }
        if (email.companyId() == null) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "The email is not linked to a company — resolve the association in Inbox first.");
        }
        String companyName = null;
        try {
            companyName = lookups.requireActiveCompany(owner,
                    String.valueOf(email.companyId()), "companyId").getCompanyName();
        } catch (BusinessException ex) {
            if (ex.errorKey() == ErrorKey.NOT_FOUND) {
                companyName = null;
            } else {
                throw ex;
            }
        }

        RfqTextExtractor.Extracted extracted = RfqTextExtractor.analyze(email.subject(), email.body());
        String existing = mapper.findCodeBySourceEmail(ownerId, emailId);
        String opportunityCode = opportunityMapper.findLatestOpenCode(ownerId, email.companyId());
        String body = email.body() == null ? "" : email.body().replaceFirst("^\\[DEMO]\\s*", "");
        String note = "From email #" + emailId + ": \"" + excerpt(body, 160) + "\"";
        return new SalesDtos.RfqPrefill(text(email.companyId()), companyName, text(email.contactId()),
                text(emailId), email.subject(), existing, opportunityCode, extracted.product(),
                extracted.quantity(), specOf(toJson(extracted.spec())), extracted.deliveryText(),
                extracted.rfqDetected(), note, "Rule-based keyword extraction — check every value");
    }

    // ------------------------------------------------------------------ 创建

    @Transactional
    public SalesDtos.RfqView create(AuthenticatedOwner owner, SalesPayloads.RfqCreatePayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null) {
            SalesSupport.invalid("companyId", FieldErrorItem.REQUIRED, "Request body is required");
        }
        CompanyRowDto company = lookups.requireActiveCompany(owner, payload.companyId(), "companyId");
        long companyId = SalesLookups.parseId(company.getId(), "companyId");
        String contactId = SalesSupport.trimToNull(payload.contactId());
        lookups.optionalContact(owner, contactId, company.getId());

        String product = SalesSupport.trimToNull(payload.product());
        if (product == null) {
            product = "PCB";
        }
        if (!SalesSupport.PRODUCTS.contains(product)) {
            SalesSupport.invalid("product", FieldErrorItem.INVALID_VALUE,
                    "product must be one of " + String.join(", ", SalesSupport.PRODUCTS));
        }
        int quantity = SalesSupport.requirePositiveInt(payload.quantity(), 10_000_000, "quantity");
        LocalDate deliveryDate = SalesSupport.parseDate(payload.deliveryDate(), "deliveryDate");
        String note = SalesSupport.optionalText(payload.note(), 500, "note");
        String specJson = toJson(normalizeSpec(payload.spec()));

        Long sourceEmailId = payload.sourceEmailId();
        SalesInboxMapper.InboxRow sourceEmail = null;
        if (sourceEmailId != null) {
            sourceEmail = inboxMapper.find(ownerId, sourceEmailId);
            if (sourceEmail == null) {
                SalesSupport.invalid("sourceEmailId", FieldErrorItem.INVALID_VALUE,
                        "sourceEmailId does not exist");
            }
            String existing = mapper.findCodeBySourceEmail(ownerId, sourceEmailId);
            if (existing != null) {
                throw duplicateEmail(sourceEmailId, existing);
            }
        }

        Long opportunityId = null;
        String opportunityCode = SalesSupport.trimToNull(payload.opportunityId());
        if (opportunityCode != null) {
            Long existingId = opportunityMapper.findIdByCode(ownerId, opportunityCode);
            if (existingId == null) {
                throw BusinessException.notFound("Opportunity " + opportunityCode + " not found.");
            }
            OpportunityMapper.BasicRow opportunity = opportunityMapper.findById(ownerId, existingId);
            if (opportunity == null) {
                throw BusinessException.notFound("Opportunity " + opportunityCode + " not found.");
            }
            if (!opportunity.companyId().equals(companyId)) {
                SalesSupport.invalid("opportunityId", FieldErrorItem.INVALID_VALUE,
                        "The opportunity belongs to another company");
            }
            opportunityId = opportunity.id();
        } else if (!Boolean.FALSE.equals(payload.createOpportunity())) {
            String created = opportunityWriter.create(ownerId, companyId,
                    contactId == null ? null : SalesLookups.parseId(contactId, "contactId"),
                    product + " RFQ · " + stripDemo(company.getCompanyName()), null, "USD",
                    "RFQ_RECEIVED", null, "Created from RFQ");
            opportunityId = opportunityMapper.findIdByCode(ownerId, created);
        }

        String code = mapper.nextCode();
        OffsetDateTime now = SalesSupport.now();
        OffsetDateTime receivedAt = sourceEmail != null && sourceEmail.receivedAt() != null
                ? sourceEmail.receivedAt() : now;
        try {
            mapper.insert(IdWorker.getId(), ownerId, code, companyId,
                    contactId == null ? null : SalesLookups.parseId(contactId, "contactId"),
                    opportunityId, product, specJson, quantity, deliveryDate, "NEW", receivedAt,
                    sourceEmailId, note, 1L, now, now);
        } catch (DuplicateKeyException ex) {
            // 并发下两请求同时通过了上面的先查，这里由部分唯一索引兜底。
            String existing = sourceEmailId == null ? null : mapper.findCodeBySourceEmail(ownerId, sourceEmailId);
            throw existing == null ? ex : duplicateEmail(sourceEmailId, existing);
        }

        events.record(ownerId, SalesEvents.RFQ, mapper.findIdByCode(ownerId, code), "Received",
                sourceEmailId == null ? "Created manually" : "Created from email #" + sourceEmailId);

        if (opportunityId != null) {
            opportunityWriter.advance(ownerId, opportunityId, STAGES_BEFORE_RFQ, "RFQ_RECEIVED");
        }
        if (sourceEmail != null && !"OUTBOUND".equals(sourceEmail.direction())) {
            inboxMapper.markHandled(ownerId, sourceEmailId, companyId,
                    contactId == null ? null : SalesLookups.parseId(contactId, "contactId"),
                    "RFQ " + code + " created");
        }
        return toView(require(ownerId, code), List.of());
    }

    // ------------------------------------------------------------------ 更新

    @Transactional
    public SalesDtos.RfqDetail update(AuthenticatedOwner owner, String code,
                                      SalesPayloads.RfqUpdatePayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null) {
            SalesSupport.invalid("status", FieldErrorItem.REQUIRED, "Request body is required");
        }
        RfqMapper.Row row = require(ownerId, code);
        boolean closed = Set.of("WON", "LOST", "CANCELLED").contains(row.status());
        if (closed && payload.status() == null) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Closed RFQs are read-only — reopen is not supported, create a new RFQ instead.");
        }

        boolean statusOnly = payload.status() != null && payload.product() == null;
        if (closed && (payload.product() != null || payload.quantity() != null
                || payload.spec() != null || payload.note() != null
                || payload.deliveryDate() != null)) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Closed RFQs are read-only — create a new RFQ for further changes.");
        }
        String product = row.product();
        int quantity = row.quantity() == null ? 1 : row.quantity();
        LocalDate deliveryDate = row.deliveryDate();
        String note = row.note();
        String specJson = row.spec();

        if (!statusOnly) {
            String requested = SalesSupport.trimToNull(payload.product());
            if (requested != null) {
                if (!SalesSupport.PRODUCTS.contains(requested)) {
                    SalesSupport.invalid("product", FieldErrorItem.INVALID_VALUE,
                            "product must be one of " + String.join(", ", SalesSupport.PRODUCTS));
                }
                product = requested;
            }
            if (payload.quantity() != null) {
                quantity = SalesSupport.requirePositiveInt(payload.quantity(), 10_000_000, "quantity");
            }
            if (payload.deliveryDate() != null) {
                deliveryDate = SalesSupport.parseDate(payload.deliveryDate(), "deliveryDate");
            }
            if (payload.note() != null || payload.product() != null) {
                note = SalesSupport.optionalText(payload.note(), 500, "note");
            }
            if (payload.spec() != null) {
                specJson = toJson(normalizeSpec(payload.spec()));
            }
        }

        String targetStatus = row.status();
        String reason = SalesSupport.optionalText(payload.reason(), 255, "reason");
        if (payload.status() != null && !payload.status().isBlank()) {
            targetStatus = payload.status().trim();
            if (!SalesSupport.RFQ_STATUSES.contains(targetStatus)) {
                SalesSupport.invalid("status", FieldErrorItem.INVALID_VALUE,
                        "Unknown RFQ status: " + targetStatus);
            }
            if (!targetStatus.equals(row.status())) {
                if (!SalesSupport.rfqTransitionAllowed(row.status(), targetStatus)) {
                    throw new BusinessException(ErrorKey.STATE_CONFLICT,
                            "Cannot change a " + row.status() + " RFQ to " + targetStatus + ".");
                }
                if (Set.of("LOST", "CANCELLED").contains(targetStatus)
                        && (reason == null || reason.length() < 3)) {
                    SalesSupport.invalid("reason", FieldErrorItem.REQUIRED,
                            "A reason of at least 3 characters is required");
                }
            }
        }

        long expectedVersion = payload.version() == null ? row.version() : payload.version();
        int updated = mapper.updateWithVersion(row.id(), ownerId, expectedVersion, product, specJson,
                quantity, deliveryDate, targetStatus, note, SalesSupport.now());
        if (updated == 0) {
            throw new BusinessException(ErrorKey.STALE_VERSION,
                    "The RFQ was changed by someone else; reload and try again.",
                    ErrorDetails.builder(ErrorKey.STALE_VERSION.name())
                            .put("currentVersion", row.version())
                            .put("expectedVersion", expectedVersion).build());
        }

        List<String> changes = new ArrayList<>();
        if (!row.status().equals(targetStatus)) {
            changes.add("status " + row.status() + " → " + targetStatus);
        }
        if (!java.util.Objects.equals(row.quantity(), quantity)) {
            changes.add("quantity " + row.quantity() + " → " + quantity);
        }
        if (!java.util.Objects.equals(row.product(), product)) {
            changes.add("product " + row.product() + " → " + product);
        }
        if (changes.isEmpty()) {
            changes.add("details updated");
        }
        events.record(ownerId, SalesEvents.RFQ, row.id(), "Updated",
                String.join(", ", changes) + (reason == null ? "" : " — " + reason));
        return detail(owner, code);
    }

    // ------------------------------------------------------------------ 内部

    public RfqMapper.Row require(long ownerId, String code) {
        RfqMapper.Row row = mapper.findByCode(ownerId, code);
        if (row == null) {
            throw BusinessException.notFound("RFQ " + code + " not found.");
        }
        return row;
    }

    private BusinessException duplicateEmail(Long emailId, String existing) {
        return new BusinessException(ErrorKey.STATE_CONFLICT,
                "Email #" + emailId + " already has " + existing + ".",
                ErrorDetails.builder(ErrorKey.STATE_CONFLICT.name())
                        .put("existingRfqId", existing)
                        .put("sourceEmailId", emailId).build());
    }

    private SalesDtos.RfqView toView(RfqMapper.Row row, List<String> quotes) {
        return new SalesDtos.RfqView(row.code(), text(row.companyId()), text(row.contactId()),
                row.opportunityCode(), row.product(), specOf(row.spec()), specText(row.spec()),
                row.quantity() == null ? 0 : row.quantity(), SalesSupport.dateText(row.deliveryDate()),
                row.status(), SalesSupport.epochMillis(row.receivedAt()), row.sourceEmailId(),
                row.note(), row.companyName(), row.contactName(), row.opportunityName(), quotes);
    }

    /** 一页 RFQ 的报价编号：一次 IN 查询，避免按行查（Q-31 查询预算）。 */
    private Map<String, List<String>> quoteCodes(long ownerId, List<RfqMapper.Row> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> grouped = new LinkedHashMap<>();
        for (RfqMapper.QuoteCodeRow row : mapper.quoteCodes(ownerId,
                rows.stream().map(RfqMapper.Row::code).toList())) {
            grouped.computeIfAbsent(row.rfqCode(), key -> new ArrayList<>()).add(row.quotationCode());
        }
        return grouped;
    }

    private SalesPayloads.PcbSpecPayload normalizeSpec(SalesPayloads.PcbSpecPayload spec) {
        if (spec == null) {
            return new SalesPayloads.PcbSpecPayload(null, null, null, null, null, null, null);
        }
        Integer layers = spec.layers();
        if (layers != null && (layers < 1 || layers > 64)) {
            SalesSupport.invalid("spec.layers", FieldErrorItem.OUT_OF_RANGE,
                    "spec.layers must be between 1 and 64");
        }
        return new SalesPayloads.PcbSpecPayload(layers,
                cut(spec.material(), 40), cut(spec.thickness(), 20), cut(spec.copper(), 20),
                cut(spec.finish(), 40), cut(spec.size(), 40), cut(spec.minTrace(), 20));
    }

    private String toJson(SalesPayloads.PcbSpecPayload spec) {
        try {
            return objectMapper.writeValueAsString(spec);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize PCB spec", ex);
        }
    }

    private SalesDtos.PcbSpecView specOf(String json) {
        if (json == null || json.isBlank()) {
            return SalesDtos.PcbSpecView.empty();
        }
        try {
            SalesPayloads.PcbSpecPayload spec = objectMapper.readValue(json, SalesPayloads.PcbSpecPayload.class);
            return new SalesDtos.PcbSpecView(spec.layers(), spec.material(), spec.thickness(),
                    spec.copper(), spec.finish(), spec.size(), spec.minTrace());
        } catch (JsonProcessingException ex) {
            return SalesDtos.PcbSpecView.empty();
        }
    }

    private String specText(String json) {
        return specOf(json).text();
    }

    private static String cut(String value, int max) {
        String trimmed = SalesSupport.trimToNull(value);
        return trimmed == null || trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static String excerpt(String value, int max) {
        String cleaned = value.replaceAll("\\s+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }

    private static String stripDemo(String value) {
        return value == null ? "" : value.replace("[DEMO] ", "");
    }

    private static String text(Long value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String text(long value) {
        return String.valueOf(value);
    }
}
