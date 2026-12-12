package com.pcb.leadintelligence.sales.service;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.fasterxml.jackson.databind.JsonNode;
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
import com.pcb.leadintelligence.sales.support.OpportunityWriter;
import com.pcb.leadintelligence.sales.support.SalesEvents;
import com.pcb.leadintelligence.sales.support.SalesLookups;
import com.pcb.leadintelligence.sales.support.SalesSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 商机服务（API-16.01，PRD Sales）。
 *
 * <p>三条口径值得单独说明：
 * <ul>
 *   <li><b>未知估值</b>：{@code value} 为 null 的商机只计入 {@code unvalued}，绝不按 0 加入
 *       {@code valueByCurrency} / 管道汇总——否则「不知道金额」会被显示成「金额为零」。</li>
 *   <li><b>币种不合并</b>：所有汇总都是 {@code Map<币种, 金额>}，没有换算，也没有总计。</li>
 *   <li><b>阶段迁移</b>：新建只能落在未结束阶段；从赢单/输单重新打开、移到输单都必须给原因
 *       （≥3 字），移到赢单必须已有估值。违反任一规则都是 422，而不是静默改写。</li>
 * </ul>
 */
@Service
public class SalesService {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "id", "o.code",
            "name", "o.name",
            "value", "o.value",
            "stage", "o.stage",
            "updatedAt", "o.updated_at",
            "createdAt", "o.created_at",
            "lastActivityAt", "last_activity_at",
            "company", "c.company_name");

    private final OpportunityMapper mapper;
    private final OpportunityWriter writer;
    private final SalesEvents events;
    private final SalesLookups lookups;
    private final RfqService rfqService;
    private final QuotationService quotationService;

    public SalesService(OpportunityMapper mapper, OpportunityWriter writer, SalesEvents events,
                        SalesLookups lookups, RfqService rfqService, QuotationService quotationService) {
        this.mapper = mapper;
        this.writer = writer;
        this.events = events;
        this.lookups = lookups;
        this.rfqService = rfqService;
        this.quotationService = quotationService;
    }

    // ------------------------------------------------------------------ 列表

    @Transactional(readOnly = true)
    public SalesDtos.OppPage page(AuthenticatedOwner owner, PageRequest page, String keyword,
                                  String stage, String currency, String companyId,
                                  boolean includeArchived) {
        long ownerId = owner.requireOwnerId();
        String stageFilter = filter(stage, SalesSupport.STAGES, "stage");
        String currencyFilter = filter(currency, SalesSupport.CURRENCIES, "currency");
        Long companyFilter = companyId == null || companyId.isBlank()
                ? null : SalesLookups.parseId(companyId, "companyId");
        String keywordFilter = SalesSupport.trimToNull(keyword);
        SortWhitelist.Sort sort = page.sort();
        String orderBy = SalesSupport.orderBy(sort, SORT_COLUMNS, "o.code");

        List<SalesDtos.OppView> records = mapper.page(ownerId, includeArchived, keywordFilter,
                        stageFilter, currencyFilter, companyFilter, orderBy, page.size(), page.offset())
                .stream().map(this::toView).toList();

        List<OpportunityMapper.StageCurrencyRow> aggregate = mapper.aggregate(ownerId, includeArchived,
                keywordFilter, stageFilter, currencyFilter, companyFilter);

        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, Map<String, BigDecimal>> valueByCurrency = new LinkedHashMap<>();
        Map<String, Long> unvalued = new LinkedHashMap<>();
        for (String stageKey : SalesSupport.STAGES) {
            counts.put(stageKey, new long[]{0L});
            valueByCurrency.put(stageKey, new TreeMap<>());
            unvalued.put(stageKey, 0L);
        }
        Map<String, BigDecimal> pipeline = new TreeMap<>();
        Map<String, BigDecimal> won = new TreeMap<>();
        long total = 0L;
        for (OpportunityMapper.StageCurrencyRow row : aggregate) {
            counts.computeIfAbsent(row.stage(), key -> new long[]{0L})[0] += row.cnt();
            total += row.cnt();
            unvalued.merge(row.stage(), row.unvalued(), Long::sum);
            if (row.sumValue() != null) {
                valueByCurrency.computeIfAbsent(row.stage(), key -> new TreeMap<>())
                        .merge(row.currency(), row.sumValue(), BigDecimal::add);
                if (SalesSupport.OPEN_STAGES.contains(row.stage())) {
                    pipeline.merge(row.currency(), row.sumValue(), BigDecimal::add);
                }
                if ("WON".equals(row.stage())) {
                    won.merge(row.currency(), row.sumValue(), BigDecimal::add);
                }
            }
        }

        List<SalesDtos.StageStat> stats = new ArrayList<>();
        List<SalesDtos.StageOption> stageOptions = new ArrayList<>();
        for (String stageKey : SalesSupport.STAGES) {
            stats.add(new SalesDtos.StageStat(stageKey, SalesSupport.stageLabel(stageKey),
                    counts.get(stageKey)[0], valueByCurrency.get(stageKey), unvalued.get(stageKey)));
            stageOptions.add(new SalesDtos.StageOption(stageKey, SalesSupport.stageLabel(stageKey)));
        }
        return new SalesDtos.OppPage(records, total, page.page(), page.size(), stats, stageOptions,
                pipeline, won, SalesSupport.CURRENCIES);
    }

    // ------------------------------------------------------------------ 详情

    @Transactional(readOnly = true)
    public SalesDtos.OppFull detail(AuthenticatedOwner owner, String code) {
        long ownerId = owner.requireOwnerId();
        OpportunityMapper.Row row = require(ownerId, code);
        return new SalesDtos.OppFull(toView(row),
                events.history(ownerId, SalesEvents.OPPORTUNITY, row.id()),
                rfqService.listByOpportunity(ownerId, code),
                quotationService.listByOpportunity(ownerId, code));
    }

    // ------------------------------------------------------------------ 创建

    @Transactional
    public SalesDtos.OppView create(AuthenticatedOwner owner, SalesPayloads.OpportunityCreatePayload payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null) {
            SalesSupport.invalid("name", FieldErrorItem.REQUIRED, "Request body is required");
        }
        CompanyRowDto company = lookups.requireActiveCompany(owner, payload.companyId(), "companyId");
        if ("DO_NOT_CONTACT".equals(company.getLeadStatus())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "The company is marked DO_NOT_CONTACT; sales records can't be created for it.");
        }
        String companyKey = company.getId();
        String contactId = SalesSupport.trimToNull(payload.contactId());
        lookups.optionalContact(owner, contactId, companyKey);

        String name = SalesSupport.requireText(payload.name(), 1, 150, "name");
        BigDecimal value = SalesSupport.optionalMoney(payload.value(), "value");
        String currency = SalesSupport.requireCurrency(
                payload.currency() == null ? "USD" : payload.currency());
        LocalDate expectedClose = SalesSupport.parseDate(payload.expectedCloseDate(), "expectedCloseDate");
        if (SalesSupport.isPast(expectedClose)) {
            SalesSupport.invalid("expectedCloseDate", FieldErrorItem.INVALID_DATE,
                    "expectedCloseDate cannot be in the past");
        }
        String stage = payload.stage() == null || payload.stage().isBlank()
                ? "NEW_LEAD" : payload.stage().trim();
        if (!SalesSupport.stageAllowed(stage)) {
            SalesSupport.invalid("stage", FieldErrorItem.INVALID_VALUE, "Unknown opportunity stage: " + stage);
        }
        if (SalesSupport.CLOSED_STAGES.contains(stage)) {
            SalesSupport.invalid("stage", FieldErrorItem.INVALID_VALUE,
                    "New opportunities must start in an open stage");
        }

        String code = writer.create(ownerId, SalesLookups.parseId(companyKey, "companyId"),
                contactId == null ? null : SalesLookups.parseId(contactId, "contactId"),
                name, value, currency, stage, expectedClose, "Created manually");
        return toView(require(ownerId, code));
    }

    // ------------------------------------------------------------------ 更新（含阶段迁移）

    /**
     * 部分更新：<b>未出现的字段保持原值</b>，显式 {@code null} 才是清空。
     *
     * <p>这不是「宽松」，而是唯一能同时满足两种真实调用方的语义：
     * <ul>
     *   <li>编辑表单发送完整字段（含 {@code value:null} 表示「清空估值」）；</li>
     *   <li>赢单建议只发送 {@code {value,currency,version}} 或 {@code {stage,reason,version}}，
     *       不能因为没带 {@code name} 就把名字清空，也不能因为没带 {@code value} 就把刚填的金额清掉。</li>
     * </ul>
     * 用 {@code JsonNode} 而不是 record，是为了区分「字段缺失」与「字段为 null」——
     * Java record 反序列化后两者都是 null。
     */
    @Transactional
    public SalesDtos.OppFull update(AuthenticatedOwner owner, String code, JsonNode payload) {
        long ownerId = owner.requireOwnerId();
        if (payload == null || !payload.isObject()) {
            SalesSupport.invalid("name", FieldErrorItem.REQUIRED, "Request body is required");
        }
        OpportunityMapper.Row row = require(ownerId, code);
        // 归档公司下的商机不可再改：先恢复公司，再回来推进。
        lookups.requireActiveCompany(owner, String.valueOf(row.companyId()), "companyId");

        boolean hasName = payload.hasNonNull("name");
        String name = SalesSupport.requireText(hasName ? payload.get("name").asText() : row.name(),
                1, 150, "name");
        boolean hasValue = payload.has("value");
        BigDecimal value = hasValue
                ? (payload.get("value").isNull() ? null
                    : SalesSupport.optionalMoney(payload.get("value").decimalValue(), "value"))
                : row.value();
        String currency = SalesSupport.requireCurrency(payload.hasNonNull("currency")
                ? payload.get("currency").asText() : row.currency());
        LocalDate expectedClose = payload.has("expectedCloseDate")
                ? SalesSupport.parseDate(payload.get("expectedCloseDate").isNull()
                    ? null : payload.get("expectedCloseDate").asText(), "expectedCloseDate")
                : row.expectedCloseDate();
        String reason = SalesSupport.optionalText(
                payload.hasNonNull("reason") ? payload.get("reason").asText() : null, 255, "reason");

        String targetStage = payload.hasNonNull("stage")
                ? payload.get("stage").asText().trim() : row.stage();
        if (!SalesSupport.stageAllowed(targetStage)) {
            SalesSupport.invalid("stage", FieldErrorItem.INVALID_VALUE,
                    "Unknown opportunity stage: " + targetStage);
        }
        validateTransition(row.stage(), targetStage, value, reason);

        boolean hasContact = payload.has("contactId");
        String contactId = hasContact
                ? (payload.get("contactId").isNull() ? null : payload.get("contactId").asText())
                : (row.contactId() == null ? null : String.valueOf(row.contactId()));
        if (hasContact) {
            lookups.optionalContact(owner, contactId, String.valueOf(row.companyId()));
        }

        OffsetDateTime now = SalesSupport.now();
        OffsetDateTime closedAt;
        if (SalesSupport.CLOSED_STAGES.contains(targetStage)) {
            closedAt = row.closedAt() != null ? row.closedAt() : now;
        } else {
            closedAt = null;
        }
        String lostReason = "LOST".equals(targetStage) ? reason : null;

        long expectedVersion = payload.hasNonNull("version")
                ? payload.get("version").asLong() : row.version();
        int updated = mapper.updateWithVersion(row.id(), ownerId, expectedVersion, name, value, currency,
                targetStage, expectedClose, closedAt, lostReason,
                contactId == null ? null : SalesLookups.parseId(contactId, "contactId"), now);
        if (updated == 0) {
            throw new BusinessException(ErrorKey.STALE_VERSION,
                    "The opportunity was changed by someone else; reload and try again.",
                    ErrorDetails.builder(ErrorKey.STALE_VERSION.name())
                            .put("currentVersion", row.version())
                            .put("expectedVersion", expectedVersion).build());
        }

        if (!row.stage().equals(targetStage)) {
            events.record(ownerId, SalesEvents.OPPORTUNITY, row.id(), "Stage moved",
                    row.stage() + " → " + targetStage + (reason == null ? "" : " — " + reason));
        } else {
            events.record(ownerId, SalesEvents.OPPORTUNITY, row.id(), "Opportunity updated",
                    value == null ? "No value" : value.toPlainString() + " " + currency);
        }
        return detail(owner, code);
    }

    /** 阶段迁移规则（违反即 422，不做静默修正）。 */
    private void validateTransition(String from, String to, BigDecimal value, String reason) {
        boolean reopening = SalesSupport.CLOSED_STAGES.contains(from)
                && !SalesSupport.CLOSED_STAGES.contains(to);
        if (reopening && (reason == null || reason.length() < 3)) {
            SalesSupport.invalid("reason", FieldErrorItem.REQUIRED,
                    "A reason is required to reopen a closed opportunity");
        }
        if ("LOST".equals(to) && !"LOST".equals(from)
                && (reason == null || reason.length() < 3)) {
            SalesSupport.invalid("reason", FieldErrorItem.REQUIRED,
                    "A lost reason of at least 3 characters is required");
        }
        if ("WON".equals(to) && !"WON".equals(from) && value == null) {
            SalesSupport.invalid("value", FieldErrorItem.REQUIRED,
                    "Set the deal value before marking the opportunity as won");
        }
    }

    // ------------------------------------------------------------------ 内部

    public OpportunityMapper.Row require(long ownerId, String code) {
        OpportunityMapper.Row row = mapper.findByCode(ownerId, code);
        if (row == null) {
            throw BusinessException.notFound("Opportunity " + code + " not found.");
        }
        return row;
    }

    private SalesDtos.OppView toView(OpportunityMapper.Row row) {
        return new SalesDtos.OppView(
                row.code(),
                row.companyId() == null ? null : String.valueOf(row.companyId()),
                row.contactId() == null ? null : String.valueOf(row.contactId()),
                row.name(), row.value(), row.currency(), row.stage(),
                SalesSupport.stageLabel(row.stage()),
                SalesSupport.dateText(row.expectedCloseDate()),
                SalesSupport.epochMillis(row.createdAt()),
                SalesSupport.epochMillis(row.updatedAt()),
                SalesSupport.epochMillisOrNull(row.closedAt()),
                row.lostReason(), row.version() == null ? 1L : row.version(),
                row.companyName(), Boolean.TRUE.equals(row.companyArchived()),
                row.leadGrade(), row.countryCode(), row.leadStatus(), row.contactName(),
                SalesSupport.epochMillisOrNull(row.lastActivityAt()),
                row.rfqCount(), row.quoteCount());
    }

    private String filter(String raw, List<String> allowed, String field) {
        String value = SalesSupport.trimToNull(raw);
        if (value == null) {
            return null;
        }
        String normalized = field.equals("currency") ? value.toUpperCase(java.util.Locale.ROOT) : value;
        if (!allowed.contains(normalized)) {
            throw new BusinessException(ErrorKey.UNSUPPORTED_FILTER,
                    "Unsupported " + field + " filter: " + value,
                    ErrorDetails.of(ErrorKey.UNSUPPORTED_FILTER.name(),
                            List.of(new FieldErrorItem(field, FieldErrorItem.UNSUPPORTED_FILTER,
                                    "allowed values are " + String.join(",", allowed)))));
        }
        return normalized;
    }
}
