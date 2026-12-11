package com.pcb.leadintelligence.customs.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.domain.AuditEvent;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.customs.domain.TradeRecord;
import com.pcb.leadintelligence.customs.dto.CompanyTradePageDto;
import com.pcb.leadintelligence.customs.dto.CompanyTradeSummaryDto;
import com.pcb.leadintelligence.customs.dto.TradeLinkPayload;
import com.pcb.leadintelligence.customs.dto.TradeListQuery;
import com.pcb.leadintelligence.customs.dto.TradeRecordDetailDto;
import com.pcb.leadintelligence.customs.dto.TradeRecordDto;
import com.pcb.leadintelligence.customs.dto.TradeRecordListDto;
import com.pcb.leadintelligence.customs.dto.TradeRecordStatsDto;
import com.pcb.leadintelligence.customs.mapper.TradeRecordMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.PageResult;
import com.pcb.leadintelligence.platform.web.SortWhitelist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 海关交易记录的读取与人工关联（J20 / API-09.03）。
 *
 * <p>业务约束（DATA-SOURCE §5）：
 * <ul>
 *   <li>列表统计与分页共用一套 WHERE 条件，返回的 {@code stats} 是筛选后的全量口径，
 *       不受当前页影响——列表、公司 Tab 与导出因此同口径；</li>
 *   <li>关联必须有证据（reason），取消关联同样留原因；歧义记录保持未关联；</li>
 *   <li>金额、数量、重量为 {@code null} 表示「供应商未提供」，任何环节都不以 0 代替；</li>
 *   <li>不同币种不汇总：{@code valueByCurrency} 只分币种合计，绝不跨币种相加。</li>
 * </ul>
 *
 * <p>SQL 预算：列表固定 2 条 SELECT（分页 + 聚合），公司 Tab 固定 3 条
 * （公司存在性 + 分页 + 汇总/币种），详情固定 2 条（行 + 审计历史）。
 */
@Service
public class TradeService {

    private static final Logger log = LoggerFactory.getLogger(TradeService.class);

    /** 审计实体类型：交易记录（详情页历史从这里取）。 */
    static final String AUDIT_ENTITY = "trade_record";
    static final String ACTION_LINKED = "trade.linked";
    static final String ACTION_UNLINKED = "trade.unlinked";

    private final TradeRecordMapper tradeRecordMapper;
    private final CompanyMapper companyMapper;
    private final AuditEventMapper auditEventMapper;
    private final ObjectMapper objectMapper;

    public TradeService(TradeRecordMapper tradeRecordMapper, CompanyMapper companyMapper,
                        AuditEventMapper auditEventMapper, ObjectMapper objectMapper) {
        this.tradeRecordMapper = tradeRecordMapper;
        this.companyMapper = companyMapper;
        this.auditEventMapper = auditEventMapper;
        this.objectMapper = objectMapper;
    }

    /** {@code GET /api/v1/customs/records}：分页 + 冻结口径 stats。 */
    @Transactional(readOnly = true)
    public TradeRecordListDto list(Long ownerId, TradeListQuery query) {
        PageRequest page = query.pageRequest();
        List<TradeRecord> rows = tradeRecordMapper.pageRows(ownerId, query.companyId(), query.keyword(),
                query.hsCode(), query.country(), query.link(), query.relevance(), query.days(),
                orderBy(page.sort()), page.size(), (int) page.offset());
        TradeRecordMapper.TradeStatsAggregate stats = tradeRecordMapper.aggregateStats(ownerId,
                query.companyId(), query.keyword(), query.hsCode(), query.country(), query.link(),
                query.relevance(), query.days());
        return new TradeRecordListDto(toDtos(rows), stats.total(), page.page(), page.size(),
                toStats(stats));
    }

    /** {@code GET /api/v1/customs/records/{id}}：详情 + 关联/取消关联历史。 */
    @Transactional(readOnly = true)
    public TradeRecordDetailDto detail(Long ownerId, String recordId) {
        long id = parseId(recordId);
        TradeRecord record = tradeRecordMapper.findById(ownerId, id);
        if (record == null) {
            throw BusinessException.notFound("Trade record " + recordId + " not found");
        }
        return new TradeRecordDetailDto(toDto(record), history(ownerId, id));
    }

    /**
     * {@code POST /api/v1/customs/records/{id}/link}：关联（companyId 有值）或取消关联（null）。
     *
     * <p>两种方向都要求 reason：记录只有在说明「为什么属于这家公司」之后才算证据，
     * 取消关联也要留原因。写交易行与写审计在同一事务，避免出现「已改关联但没有历史」。
     */
    @Transactional
    public TradeRecordDto link(AuthenticatedOwner owner, String recordId, TradeLinkPayload payload) {
        Long ownerId = owner.requireOwnerId();
        long id = parseId(recordId);
        String reason = payload == null || payload.getReason() == null ? null : payload.getReason().trim();
        if (reason == null || reason.isBlank()) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("reason", FieldErrorItem.REQUIRED,
                            "Explain why this record belongs to the company (evidence)")
                    .build(), "reason is required");
        }
        if (reason.length() > 300) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("reason", FieldErrorItem.OUT_OF_RANGE, "reason must be at most 300 characters")
                    .build(), "reason must be at most 300 characters");
        }
        TradeRecord record = tradeRecordMapper.findById(ownerId, id);
        if (record == null) {
            throw BusinessException.notFound("Trade record " + recordId + " not found");
        }
        Long target = payload.getCompanyId();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (target == null) {
            if (record.getCompanyId() == null) {
                throw new BusinessException(ErrorKey.STATE_CONFLICT, "Record is not linked");
            }
            Long previous = record.getCompanyId();
            if (tradeRecordMapper.unlink(ownerId, id) == 0) {
                throw BusinessException.notFound("Trade record " + recordId + " not found");
            }
            audit(owner, id, ACTION_UNLINKED, Map.of("companyId", previous),
                    reasonMap(null, reason), now.toInstant());
            log.info("交易记录取消关联 owner={} record={} previousCompany={}",
                    ownerId, id, previous);
            return toDto(tradeRecordMapper.findById(ownerId, id));
        }

        Company company = companyMapper.findById(ownerId, target);
        if (company == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("companyId", FieldErrorItem.INVALID_VALUE, "Select an active company")
                    .build(), "Select an active company");
        }
        if (company.getArchivedAt() != null) {
            throw new BusinessException(ErrorKey.COMPANY_ARCHIVED, "The company is archived.");
        }
        if (target.equals(record.getCompanyId())) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Already linked to this company");
        }
        Long previous = record.getCompanyId();
        if (tradeRecordMapper.link(ownerId, id, target, now) == 0) {
            throw BusinessException.notFound("Trade record " + recordId + " not found");
        }
        audit(owner, id, ACTION_LINKED, reasonMap(previous, null), reasonMap(target, reason),
                now.toInstant());
        log.info("交易记录已人工关联 owner={} record={} company={} (was {})",
                ownerId, id, target, previous);
        return toDto(tradeRecordMapper.findById(ownerId, id));
    }

    /**
     * {@code GET /api/v1/companies/{companyId}/trade-records}：公司交易 Tab。
     *
     * <p>父公司不存在（或属于其他 Owner）时 404，而不是空列表——空列表会被前端当成
     * 「这家公司没有交易」，语义不同。汇总按整家公司算，不受分页影响。
     */
    @Transactional(readOnly = true)
    public CompanyTradePageDto byCompany(Long ownerId, String companyId, TradeListQuery query) {
        Company company = companyMapper.findById(ownerId, parseCompanyId(companyId));
        if (company == null) {
            throw BusinessException.notFound("Company " + companyId + " not found");
        }
        PageRequest page = query.pageRequest();
        List<TradeRecord> rows = tradeRecordMapper.pageRows(ownerId, company.getId(), query.keyword(),
                query.hsCode(), query.country(), query.link(), query.relevance(), query.days(),
                orderBy(page.sort()), page.size(), (int) page.offset());
        TradeRecordMapper.TradeStatsAggregate stats = tradeRecordMapper.aggregateStats(ownerId,
                company.getId(), query.keyword(), query.hsCode(), query.country(), query.link(),
                query.relevance(), query.days());
        Map<String, BigDecimal> byCurrency = new LinkedHashMap<>();
        for (TradeRecordMapper.CurrencySum sum : tradeRecordMapper.sumByCurrency(ownerId, company.getId())) {
            byCurrency.put(sum.currency(), sum.total() == null ? BigDecimal.ZERO : sum.total());
        }
        TradeRecordMapper.CompanyTradeAggregate aggregate =
                tradeRecordMapper.aggregateByCompany(ownerId, company.getId());
        CompanyTradeSummaryDto summary = new CompanyTradeSummaryDto(stats.total(), stats.pcbHs(),
                aggregate.lastPcb() == null ? null : aggregate.lastPcb().toString(),
                byCurrency, stats.unknownValue());
        return new CompanyTradePageDto(toDtos(rows), stats.total(), page.page(), page.size(), summary);
    }

    // ------------------------------------------------------------------ 内部

    /** 排序白名单 → 固定 SQL 片段；未知字段已由 {@link SortWhitelist} 拒绝（422）。 */
    private String orderBy(SortWhitelist.Sort sort) {
        String column = switch (sort.field()) {
            case "shipmentDate" -> "tr.shipment_date";
            case "value" -> "tr.value";
            case "quantity" -> "tr.quantity";
            case "importer" -> "tr.importer";
            default -> throw new BusinessException(ErrorKey.UNSUPPORTED_SORT, "Unsupported sort field");
        };
        String direction = sort.direction().sql().toUpperCase(java.util.Locale.ROOT);
        String nulls = ("value".equals(sort.field()) || "quantity".equals(sort.field()))
                ? " NULLS LAST"
                : "";
        // 同值行用 id 兜底，保证翻页稳定（否则同一天的记录可能重复/漏出）。
        return " ORDER BY " + column + " " + direction + nulls + ", tr.id DESC";
    }

    private List<TradeRecordDto> toDtos(List<TradeRecord> rows) {
        List<TradeRecordDto> dtos = new ArrayList<>(rows.size());
        for (TradeRecord row : rows) {
            dtos.add(toDto(row));
        }
        return dtos;
    }

    private TradeRecordDto toDto(TradeRecord row) {
        if (row == null) {
            return null;
        }
        return TradeRecordDto.from(row, row.getCompanyName(), Boolean.TRUE.equals(row.getCompanyArchived()));
    }

    private TradeRecordStatsDto toStats(TradeRecordMapper.TradeStatsAggregate stats) {
        List<String> currencies = new ArrayList<>();
        if (stats.currencies() != null && !stats.currencies().isBlank()) {
            for (String code : stats.currencies().split(",")) {
                if (!code.isBlank()) {
                    currencies.add(code.trim());
                }
            }
        }
        currencies.sort(String::compareTo);
        return new TradeRecordStatsDto(stats.total(), stats.linked(), stats.unlinked(), stats.pcbHs(),
                stats.unknownValue(), currencies);
    }

    /** 关联历史：审计事件（trade.linked / trade.unlinked）按时间倒序展示。 */
    private List<TradeRecordDetailDto.HistoryEntry> history(Long ownerId, long recordId) {
        List<AuditEvent> events = auditEventMapper.findForEntity(ownerId, AUDIT_ENTITY, recordId);
        List<TradeRecordDetailDto.HistoryEntry> history = new ArrayList<>(events.size());
        for (AuditEvent event : events) {
            Long companyId = ACTION_UNLINKED.equals(event.getAction())
                    ? mapLong(event.getBeforeData(), "companyId")
                    : mapLong(event.getAfterData(), "companyId");
            String reason = mapString(event.getAfterData(), "reason");
            String text = ACTION_UNLINKED.equals(event.getAction())
                    ? "Unlinked from #" + (companyId == null ? "?" : companyId)
                    : "Linked to #" + (companyId == null ? "?" : companyId);
            history.add(new TradeRecordDetailDto.HistoryEntry(
                    event.getOccurredAt() == null ? 0L : event.getOccurredAt().toEpochMilli(),
                    text, reason));
        }
        return history;
    }

    private void audit(AuthenticatedOwner owner, long recordId, String action,
                       Map<String, Object> before, Map<String, Object> after, Instant at) {
        auditEventMapper.insert(IdWorker.getId(), owner.requireOwnerId(), AUDIT_ENTITY, recordId,
                action, owner.requireUserId(), null, toJson(before), toJson(after), at);
    }

    private Map<String, Object> reasonMap(Long companyId, String reason) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("companyId", companyId);
        if (reason != null) {
            map.put("reason", reason);
        }
        return map;
    }

    private String toJson(Map<String, Object> value) {
        try {
            return value == null ? null : objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize trade audit payload", ex);
        }
    }

    private Long mapLong(Object source, String key) {
        Map<?, ?> map = asMap(source);
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.valueOf(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String mapString(Object source, String key) {
        Map<?, ?> map = asMap(source);
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 审计 JSONB 列在自定义 @Select 下可能以 JSON 文本返回（未走实体 resultMap），
     * 这里同时接受 Map 与 JSON 文本两种形态，避免历史事件静默丢失公司 ID。
     */
    private Map<?, ?> asMap(Object source) {
        if (source instanceof Map<?, ?> map) {
            return map;
        }
        if (source == null) {
            return null;
        }
        // JSONB 列在自定义 @Select 下可能以 JSON 文本或驱动包装类型（PGobject）返回，
        // 统一转成文本再解析；解析不出对象就返回 null，不猜测结构。
        String text = String.valueOf(source);
        if (text.isBlank() || !text.trim().startsWith("{")) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = objectMapper.readTree(text);
            return node.isObject() ? objectMapper.convertValue(node, Map.class) : null;
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    private static long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw BusinessException.notFound("Trade record " + value + " not found");
        }
    }

    private static long parseCompanyId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw BusinessException.notFound("Company " + value + " not found");
        }
    }
}
