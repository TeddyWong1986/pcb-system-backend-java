package com.pcb.leadintelligence.sales.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.SortWhitelist;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.dto.SalesPayloads;
import com.pcb.leadintelligence.sales.mapper.OpportunityMapper;
import com.pcb.leadintelligence.sales.mapper.QuotationMapper;
import com.pcb.leadintelligence.sales.mapper.RfqMapper;
import com.pcb.leadintelligence.sales.support.OpportunityWriter;
import com.pcb.leadintelligence.sales.support.SalesEvents;
import com.pcb.leadintelligence.sales.support.SalesLookups;
import com.pcb.leadintelligence.sales.support.SalesSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 报价服务（API-16.03/16.04，PRD Sales）。
 *
 * <p>三条规则是 J22 的核心：
 * <ol>
 *   <li><b>快照与版本</b>：每次创建/编辑都写一行 {@code quotation_versions}（含当次完整快照）。
 *       编辑带 {@code version} 时走乐观锁，冲突返回 {@code 409 STALE_VERSION}；
 *       已发出的报价不可编辑（{@code 409 STATE_CONFLICT}），只能改状态或新开一张。</li>
 *   <li><b>发信链路复用</b>：标记 SENT 时若带 {@code jobId}，只接受<b>同一客户</b>的真实发信任务；
 *       没有任务就必须写清发送方式（note ≥3 字）。这里不伪造「已送达」，
 *       事件文案明确写「queued — not proof of delivery」。</li>
 *   <li><b>币种分组</b>：未结（SENT）与已接受（ACCEPTED）分别按币种求和，不做汇率换算。</li>
 * </ol>
 */
@Service
public class QuotationService {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "id", "q.code",
            "product", "q.product",
            "quantity", "q.quantity",
            "unitPrice", "q.unit_price",
            "totalAmount", "q.total_amount",
            "validUntil", "q.valid_until",
            "status", "eff_status",
            "createdAt", "q.created_at",
            "customer", "c.company_name");

    private static final Set<String> STAGES_BEFORE_QUOTATION =
            Set.of("NEW_LEAD", "CONTACTED", "REPLIED", "QUALIFIED", "RFQ_RECEIVED");

    private final QuotationMapper mapper;
    private final RfqMapper rfqMapper;
    private final OpportunityMapper opportunityMapper;
    private final OpportunityWriter opportunityWriter;
    private final SalesEvents events;
    private final SalesLookups lookups;
    private final EmailSendJobMapper emailSendJobMapper;
    private final ObjectMapper objectMapper;

    public QuotationService(QuotationMapper mapper, RfqMapper rfqMapper,
                            OpportunityMapper opportunityMapper, OpportunityWriter opportunityWriter,
                            SalesEvents events, SalesLookups lookups,
                            EmailSendJobMapper emailSendJobMapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.rfqMapper = rfqMapper;
        this.opportunityMapper = opportunityMapper;
        this.opportunityWriter = opportunityWriter;
        this.events = events;
        this.lookups = lookups;
        this.emailSendJobMapper = emailSendJobMapper;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 列表

    @Transactional(readOnly = true)
    public SalesDtos.QuotationPage page(AuthenticatedOwner owner, PageRequest page, String keyword,
                                        String status, String currency) {
        long ownerId = owner.requireOwnerId();
        String statusFilter = status == null || status.isBlank() ? null : status.trim();
        if (statusFilter != null && !SalesSupport.QUOTATION_STATUSES.contains(statusFilter)) {
            throw new BusinessException(ErrorKey.UNSUPPORTED_FILTER,
                    "Unsupported status filter: " + status,
                    ErrorDetails.of(ErrorKey.UNSUPPORTED_FILTER.name(),
                            List.of(new FieldErrorItem("status", FieldErrorItem.UNSUPPORTED_FILTER,
                                    "allowed values are " + String.join(",",
                                            SalesSupport.QUOTATION_STATUSES)))));
        }
        String currencyFilter = currency == null || currency.isBlank()
                ? null : SalesSupport.requireCurrency(currency);
        String keywordFilter = SalesSupport.trimToNull(keyword);
        String orderBy = SalesSupport.orderBy(page.sort(), SORT_COLUMNS, "q.code");

        List<SalesDtos.QuotationView> records = mapper.page(ownerId, keywordFilter, statusFilter,
                        currencyFilter, orderBy, page.size(), page.offset())
                .stream().map(this::toView).toList();

        Map<String, Long> counts = new LinkedHashMap<>();
        for (String key : SalesSupport.QUOTATION_STATUSES) {
            counts.put(key, 0L);
        }
        Map<String, BigDecimal> open = new TreeMap<>();
        Map<String, BigDecimal> accepted = new TreeMap<>();
        long total = 0L;
        for (QuotationMapper.StatusCurrencyRow row : mapper.aggregate(ownerId, null, null)) {
            counts.merge(row.effStatus(), row.cnt(), Long::sum);
            total += row.cnt();
            if ("SENT".equals(row.effStatus()) && row.amount() != null) {
                open.merge(row.currency(), row.amount(), BigDecimal::add);
            }
            if ("ACCEPTED".equals(row.effStatus()) && row.amount() != null) {
                accepted.merge(row.currency(), row.amount(), BigDecimal::add);
            }
        }
        SalesDtos.QuotationStats stats = new SalesDtos.QuotationStats(total,
                counts.getOrDefault("DRAFT", 0L), counts.getOrDefault("SENT", 0L),
                counts.getOrDefault("ACCEPTED", 0L), counts.getOrDefault("REJECTED", 0L),
                counts.getOrDefault("EXPIRED", 0L), counts.getOrDefault("CANCELLED", 0L));
        return new SalesDtos.QuotationPage(records, total, page.page(), page.size(),
                new LinkedHashMap<>(stats.asMap()), SalesSupport.QUOTATION_STATUSES, open, accepted,
                SalesSupport.CURRENCIES);
    }

    // ------------------------------------------------------------------ 详情

    @Transactional(readOnly = true)
    public SalesDtos.QuotationDetail detail(AuthenticatedOwner owner, String code) {
        long ownerId = owner.requireOwnerId();
        QuotationMapper.Row row = require(ownerId, code);
        return toDetail(row, events.history(ownerId, SalesEvents.QUOTATION, row.id()));
    }

    /** RFQ 抽屉用。 */
    @Transactional(readOnly = true)
    public List<SalesDtos.QuotationView> listByRfq(long ownerId, String rfqCode) {
        return mapper.findByRfqCode(ownerId, rfqCode).stream().map(this::toView).toList();
    }

    /** 商机抽屉用。 */
    @Transactional(readOnly = true)
    public List<SalesDtos.QuotationView> listByOpportunity(long ownerId, String opportunityCode) {
        return mapper.findByOpportunityCode(ownerId, opportunityCode).stream().map(this::toView).toList();
    }

    // ------------------------------------------------------------------ 创建

    @Transactional
    public SalesDtos.QuotationView create(AuthenticatedOwner owner,
                                          SalesPayloads.QuotationCreatePayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null) {
            SalesSupport.invalid("companyId", FieldErrorItem.REQUIRED, "Request body is required");
        }
        RfqMapper.Row rfq = null;
        String rfqCode = SalesSupport.trimToNull(payload.rfqId());
        if (rfqCode != null) {
            rfq = rfqMapper.findByCode(ownerId, rfqCode);
            if (rfq == null) {
                throw BusinessException.notFound("RFQ " + rfqCode + " not found.");
            }
            if (Set.of("WON", "LOST", "CANCELLED").contains(rfq.status())) {
                throw new BusinessException(ErrorKey.STATE_CONFLICT,
                        "RFQ " + rfqCode + " is " + rfq.status().toLowerCase(java.util.Locale.ROOT)
                                + " — no new quotations can be added.");
            }
        }
        String companyIdRaw = SalesSupport.trimToNull(payload.companyId());
        if (companyIdRaw == null && rfq != null) {
            companyIdRaw = String.valueOf(rfq.companyId());
        }
        if (companyIdRaw == null) {
            SalesSupport.invalid("companyId", FieldErrorItem.REQUIRED,
                    "Select an active company or an RFQ");
        }
        long companyId = SalesLookups.parseId(
                lookups.requireActiveCompany(owner, companyIdRaw, "companyId").getId(), "companyId");
        if (rfq != null && !rfq.companyId().equals(companyId)) {
            SalesSupport.invalid("companyId", FieldErrorItem.INVALID_VALUE,
                    "The RFQ belongs to another company");
        }

        String product = SalesSupport.requireText(payload.product(), 1, 150, "product");
        int quantity = SalesSupport.requirePositiveInt(payload.quantity(), 10_000_000, "quantity");
        BigDecimal unitPrice = SalesSupport.requireUnitPrice(payload.unitPrice());
        String currency = SalesSupport.requireCurrency(
                payload.currency() == null ? "USD" : payload.currency());
        LocalDate validUntil = requireValidUntil(payload.validUntil());
        String note = SalesSupport.optionalText(payload.note(), 500, "note");

        Long opportunityId = null;
        if (rfq != null && rfq.opportunityId() != null) {
            opportunityId = rfq.opportunityId();
        } else {
            String code = SalesSupport.trimToNull(payload.opportunityId());
            if (code != null) {
                Long id = opportunityMapper.findIdByCode(ownerId, code);
                if (id == null) {
                    throw BusinessException.notFound("Opportunity " + code + " not found.");
                }
                OpportunityMapper.BasicRow opportunity = opportunityMapper.findById(ownerId, id);
                if (opportunity != null && !opportunity.companyId().equals(companyId)) {
                    SalesSupport.invalid("opportunityId", FieldErrorItem.INVALID_VALUE,
                            "The opportunity belongs to another company");
                }
                opportunityId = id;
            }
        }

        Long jobId = null;
        if (payload.jobId() != null) {
            requireSendJob(ownerId, payload.jobId(), companyId);
            jobId = payload.jobId();
        }

        BigDecimal total = SalesSupport.totalOf(unitPrice, quantity);
        String code = mapper.nextCode();
        OffsetDateTime now = SalesSupport.now();
        long id = IdWorker.getId();
        mapper.insert(id, ownerId, code, rfq == null ? null : rfq.id(), companyId, opportunityId,
                product, quantity, unitPrice, currency, total, validUntil, "DRAFT", null, jobId, note,
                1L, now, now);
        snapshot(ownerId, id, 1, "DRAFT", code, rfqCode, product, quantity, unitPrice, currency, total,
                validUntil, note, now);
        events.record(ownerId, SalesEvents.QUOTATION, id, "Created",
                quantity + " × " + unitPrice.toPlainString() + " " + currency + " = "
                        + total.toPlainString() + " " + currency);
        return toView(require(ownerId, code));
    }

    // ------------------------------------------------------------------ 编辑（仅草稿）

    @Transactional
    public SalesDtos.QuotationView update(AuthenticatedOwner owner, String code,
                                          SalesPayloads.QuotationUpdatePayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null) {
            SalesSupport.invalid("product", FieldErrorItem.REQUIRED, "Request body is required");
        }
        QuotationMapper.Row row = require(ownerId, code);
        if (!"DRAFT".equals(row.storedStatus())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Only draft quotations can be edited — create a new revision instead.");
        }
        String product = SalesSupport.requireText(
                payload.product() == null ? row.product() : payload.product(), 1, 150, "product");
        int quantity = payload.quantity() == null ? row.quantity()
                : SalesSupport.requirePositiveInt(payload.quantity(), 10_000_000, "quantity");
        BigDecimal unitPrice = payload.unitPrice() == null ? row.unitPrice()
                : SalesSupport.requireUnitPrice(payload.unitPrice());
        String currency = SalesSupport.requireCurrency(
                payload.currency() == null ? row.currency() : payload.currency());
        LocalDate validUntil = payload.validUntil() == null
                ? row.validUntil() : requireValidUntil(payload.validUntil());
        String note = SalesSupport.optionalText(payload.note(), 500, "note");
        BigDecimal total = SalesSupport.totalOf(unitPrice, quantity);

        long expectedVersion = payload.version() == null ? row.version() : payload.version();
        int updated = mapper.updateWithVersion(row.id(), ownerId, expectedVersion, product, quantity,
                unitPrice, currency, total, validUntil, note, SalesSupport.now());
        if (updated == 0) {
            throw new BusinessException(ErrorKey.STALE_VERSION,
                    "The quotation was changed by someone else; reload and try again.",
                    ErrorDetails.builder(ErrorKey.STALE_VERSION.name())
                            .put("currentVersion", row.version())
                            .put("expectedVersion", expectedVersion).build());
        }
        QuotationMapper.Row fresh = require(ownerId, code);
        snapshot(ownerId, fresh.id(), fresh.version(), "DRAFT", code, fresh.rfqCode(), product, quantity,
                unitPrice, currency, total, validUntil, note, SalesSupport.now());
        events.record(ownerId, SalesEvents.QUOTATION, fresh.id(), "Edited",
                quantity + " × " + unitPrice.toPlainString() + " " + currency + " = "
                        + total.toPlainString() + " " + currency);
        return toView(fresh);
    }

    // ------------------------------------------------------------------ 状态迁移

    @Transactional
    public SalesDtos.QuotationActionResult changeStatus(AuthenticatedOwner owner, String code,
                                                        SalesPayloads.QuotationStatusPayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null || payload.status() == null || payload.status().isBlank()) {
            SalesSupport.invalid("status", FieldErrorItem.REQUIRED, "status is required");
        }
        QuotationMapper.Row row = require(ownerId, code);
        String target = payload.status().trim();
        if (!SalesSupport.QUOTATION_STATUSES.contains(target)) {
            SalesSupport.invalid("status", FieldErrorItem.INVALID_VALUE, "Unknown quotation status: " + target);
        }
        String current = row.effStatus();
        if (!SalesSupport.quotationTransitionAllowed(current, target)) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Cannot change a " + current.toLowerCase(java.util.Locale.ROOT)
                            + " quotation to " + target.toLowerCase(java.util.Locale.ROOT) + ".");
        }

        String note = SalesSupport.optionalText(payload.note(), 500, "note");
        OffsetDateTime sentAt = row.sentAt();
        Long jobId = row.jobId();
        if ("SENT".equals(target)) {
            if (payload.jobId() != null) {
                requireSendJob(ownerId, payload.jobId(), row.companyId());
                jobId = payload.jobId();
            } else if (note == null || note.length() < 3) {
                SalesSupport.invalid("note", FieldErrorItem.REQUIRED,
                        "Describe how the quotation was sent (or send it by email from the system)");
            }
            sentAt = SalesSupport.now();
        }
        if (Set.of("REJECTED", "CANCELLED").contains(target) && (note == null || note.length() < 3)) {
            SalesSupport.invalid("note", FieldErrorItem.REQUIRED, "A reason of at least 3 characters is required");
        }
        if ("EXPIRED".equals(current) && "ACCEPTED".equals(target) && (note == null || note.length() < 3)) {
            SalesSupport.invalid("note", FieldErrorItem.REQUIRED,
                    "The quotation has expired — record why it is accepted anyway");
        }

        mapper.updateStatus(row.id(), ownerId, target, sentAt, jobId, SalesSupport.now());

        String title = switch (target) {
            case "SENT" -> "Marked sent";
            case "ACCEPTED" -> "Accepted";
            case "REJECTED" -> "Rejected";
            case "CANCELLED" -> "Cancelled";
            default -> "Updated";
        };
        StringBuilder detail = new StringBuilder();
        if (jobId != null && "SENT".equals(target)) {
            detail.append("Email ").append(jobId).append(" (queued — not proof of delivery)");
        }
        if (note != null) {
            detail.append(detail.isEmpty() ? "" : " ").append(note);
        }
        events.record(ownerId, SalesEvents.QUOTATION, row.id(), title, detail.toString());

        SalesDtos.WinSuggestion suggest = null;
        if (row.opportunityId() != null) {
            if ("SENT".equals(target)) {
                opportunityWriter.advance(ownerId, row.opportunityId(), STAGES_BEFORE_QUOTATION,
                        "QUOTATION_SENT");
            }
            if ("ACCEPTED".equals(target)) {
                OpportunityMapper.BasicRow opportunity =
                        opportunityMapper.findById(ownerId, row.opportunityId());
                if (opportunity != null && !"WON".equals(opportunity.stage())) {
                    suggest = new SalesDtos.WinSuggestion(opportunity.code(), "WON",
                            row.totalAmount(), row.currency());
                }
            }
        }
        if ("SENT".equals(target) && row.rfqCode() != null) {
            Long rfqId = rfqMapper.findIdByCode(ownerId, row.rfqCode());
            if (rfqId != null) {
                if (rfqMapper.advanceStatus(rfqId, ownerId, "QUOTED", SalesSupport.now()) > 0) {
                    events.record(ownerId, SalesEvents.RFQ, rfqId, "Status changed",
                            "→ QUOTED (" + code + ")", "System");
                }
            }
        }

        QuotationMapper.Row fresh = require(ownerId, code);
        return new SalesDtos.QuotationActionResult(fresh.code(), fresh.rfqCode(),
                text(fresh.companyId()), fresh.opportunityCode(), fresh.product(), fresh.quantity(),
                fresh.unitPrice(), fresh.currency(), fresh.totalAmount(),
                SalesSupport.dateText(fresh.validUntil()), fresh.effStatus(), fresh.storedStatus(),
                SalesSupport.epochMillisOrNull(fresh.sentAt()), fresh.jobId(),
                SalesSupport.epochMillis(fresh.createdAt()), fresh.note(),
                fresh.version() == null ? 1L : fresh.version(), fresh.companyName(), suggest);
    }

    // ------------------------------------------------------------------ 内部

    public QuotationMapper.Row require(long ownerId, String code) {
        QuotationMapper.Row row = mapper.findByCode(ownerId, code);
        if (row == null) {
            throw BusinessException.notFound("Quotation " + code + " not found.");
        }
        return row;
    }

    private LocalDate requireValidUntil(String raw) {
        LocalDate validUntil = SalesSupport.parseDate(raw, "validUntil");
        if (validUntil == null) {
            SalesSupport.invalid("validUntil", FieldErrorItem.REQUIRED, "validUntil is required");
        }
        if (SalesSupport.isPast(validUntil)) {
            SalesSupport.invalid("validUntil", FieldErrorItem.INVALID_DATE,
                    "validUntil cannot be in the past");
        }
        return validUntil;
    }

    /** 发信任务必须存在、属于本 Owner 且属于同一客户；失败/取消的任务不能当作「已发送」。 */
    private void requireSendJob(long ownerId, Long jobId, long companyId) {
        EmailSendJob job = emailSendJobMapper.findById(ownerId, jobId);
        if (job == null) {
            SalesSupport.invalid("jobId", FieldErrorItem.INVALID_VALUE, "Send job does not exist");
        }
        if (job.getCompanyId() == null || job.getCompanyId() != companyId) {
            SalesSupport.invalid("jobId", FieldErrorItem.INVALID_VALUE,
                    "Send job does not belong to this customer");
        }
        if (Set.of("FAILED", "CANCELLED").contains(job.getStatus())) {
            SalesSupport.invalid("jobId", FieldErrorItem.INVALID_VALUE,
                    "Send job " + jobId + " is " + job.getStatus().toLowerCase(java.util.Locale.ROOT)
                            + "; it can't be used as proof of sending");
        }
    }

    /** 不可变快照：字段命名与 Dart/前端无关，只服务「历史可追溯」。 */
    private void snapshot(long ownerId, long quotationId, long version, String status, String code,
                          String rfqCode, String product, int quantity, BigDecimal unitPrice,
                          String currency, BigDecimal total, LocalDate validUntil, String note,
                          OffsetDateTime createdAt) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", code);
        json.put("rfqId", rfqCode);
        json.put("product", product);
        json.put("quantity", quantity);
        json.put("unitPrice", unitPrice);
        json.put("currency", currency);
        json.put("totalAmount", total);
        json.put("validUntil", validUntil == null ? null : validUntil.toString());
        json.put("status", status);
        json.put("note", note);
        try {
            mapper.insertVersion(IdWorker.getId(), ownerId, quotationId, (int) version, status, total,
                    objectMapper.writeValueAsString(json), createdAt);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize quotation snapshot", ex);
        }
    }

    private SalesDtos.QuotationView toView(QuotationMapper.Row row) {
        return new SalesDtos.QuotationView(row.code(), row.rfqCode(), text(row.companyId()),
                row.opportunityCode(), row.product(), row.quantity() == null ? 0 : row.quantity(),
                row.unitPrice(), row.currency(), row.totalAmount(),
                SalesSupport.dateText(row.validUntil()), row.effStatus(), row.storedStatus(),
                SalesSupport.epochMillisOrNull(row.sentAt()), row.jobId(),
                SalesSupport.epochMillis(row.createdAt()), row.note(),
                row.version() == null ? 1L : row.version(), row.companyName());
    }

    private SalesDtos.QuotationDetail toDetail(QuotationMapper.Row row,
                                               List<SalesDtos.SalesEventView> history) {
        return new SalesDtos.QuotationDetail(row.code(), row.rfqCode(), text(row.companyId()),
                row.opportunityCode(), row.product(), row.quantity() == null ? 0 : row.quantity(),
                row.unitPrice(), row.currency(), row.totalAmount(),
                SalesSupport.dateText(row.validUntil()), row.effStatus(), row.storedStatus(),
                SalesSupport.epochMillisOrNull(row.sentAt()), row.jobId(),
                SalesSupport.epochMillis(row.createdAt()), row.note(),
                row.version() == null ? 1L : row.version(), row.companyName(), history);
    }

    private static String text(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}
