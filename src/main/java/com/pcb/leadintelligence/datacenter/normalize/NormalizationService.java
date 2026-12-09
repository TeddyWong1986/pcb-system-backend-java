package com.pcb.leadintelligence.datacenter.normalize;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.datacenter.domain.NormalizedVersion;
import com.pcb.leadintelligence.datacenter.mapper.NormalizedVersionMapper;
import com.pcb.leadintelligence.datacenter.util.SnowflakeId;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 标准化版本服务（API-CONTRACT §3.2 Normalize / 人工更正）。
 *
 * <p>职责：
 * <ul>
 *   <li>原始记录 → 首个标准化版本（version 1，status normalized）。</li>
 *   <li>批次导入 → 一批记录共用一个 ruleVersion（规则可审计）。</li>
 *   <li>人工更正 → 追加新版本（version+1），携带 manual，记录 changes 与 issues。</li>
 * </ul>
 *
 * <p>版本号按 raw_id 递增；并发下由唯一键 (owner_id, raw_id, version) 兜底。
 */
@Service
public class NormalizationService {

    private static final Logger log = LoggerFactory.getLogger(NormalizationService.class);

    private final RawRecordMapper rawRecordMapper;
    private final NormalizedVersionMapper versionMapper;
    private final NormalizationRules rules;
    private final ObjectMapper objectMapper;

    public NormalizationService(RawRecordMapper rawRecordMapper,
                                NormalizedVersionMapper versionMapper,
                                NormalizationRules rules,
                                ObjectMapper objectMapper) {
        this.rawRecordMapper = rawRecordMapper;
        this.versionMapper = versionMapper;
        this.rules = rules;
        this.objectMapper = objectMapper;
    }

    /** 标准化单条原始记录（批次导入与单条导入共用）。 */
    public NormalizedVersion normalize(long ownerId, RawRecord raw) {
        Map<String, Object> payload = parsePayload(raw.getPayload());
        NormalizationRules.NormalizedFields fields = rules.normalizeFields(payload);
        List<NormalizationRules.Rule> applied = describeRules(payload, fields);
        return persistVersion(ownerId, raw, 1, "CLEANED", applied, null, null, null);
    }

    /**
     * 人工更正：追加新版本。
     *
     * @param manualFields 人工覆盖的字段（companyName/domain/email/...）
     * @param manualIssues 人工补充/修正的 issues
     */
    public NormalizedVersion correct(long ownerId, long rawId,
                                     Map<String, Object> manualFields,
                                     List<String> manualIssues) {
        RawRecord raw = rawRecordMapper.findByOwnerAndId(ownerId, rawId);
        if (raw == null) {
            throw new IllegalArgumentException("原始记录不存在: " + rawId);
        }
        int next = versionMapper.nextVersion(ownerId, rawId);
        Map<String, Object> payload = parsePayload(raw.getPayload());
        NormalizationRules.NormalizedFields base = rules.normalizeFields(payload);
        Map<String, Object> merged = new LinkedHashMap<>(base.toMap());
        if (manualFields != null) {
            merged.putAll(manualFields);
        }
        NormalizationRules.NormalizedFields corrected = fromMap(merged);
        List<NormalizationRules.Rule> applied = new ArrayList<>(describeRules(payload, base));
        applied.add(new NormalizationRules.Rule("manual-" + next, "manual_corrected",
                "*", json(base.toMap()), json(corrected.toMap())));
        List<String> issues = manualIssues == null ? List.of() : manualIssues;
        return persistVersion(ownerId, raw, next, "normalized", applied, corrected.toMap(), issues, merged);
    }

    /** 原始记录 → 首版（幂等：已有版本则直接返回）。 */
    public NormalizedVersion ensureFirstVersion(long ownerId, RawRecord raw) {
        NormalizedVersion existing = versionMapper.findLatest(ownerId, raw.getId());
        if (existing != null) {
            return existing;
        }
        return normalize(ownerId, raw);
    }

    /** 详情：最新版本。 */
    public NormalizedVersion latest(long ownerId, long rawId) {
        return versionMapper.findLatest(ownerId, rawId);
    }

    /** 标准化列表：该 owner 全部最新版本。 */
    public List<NormalizedVersion> latestPage(long ownerId) {
        return versionMapper.findLatestPage(ownerId);
    }

    private NormalizedVersion persistVersion(long ownerId, RawRecord raw, int version, String status,
                                             List<NormalizationRules.Rule> applied,
                                             Map<String, Object> overrides,
                                             List<String> issues,
                                             Map<String, Object> manual) {
        Map<String, Object> payload = parsePayload(raw.getPayload());
        NormalizationRules.NormalizedFields fields = rules.normalizeFields(payload);
        if (overrides != null) {
            fields = fromMap(mergedOf(fields.toMap(), overrides));
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        applied.forEach(rule -> changes.put(rule.field(), rule.to()));
        NormalizedVersion row = new NormalizedVersion();
        row.setId(SnowflakeId.next());
        row.setOwnerId(ownerId);
        row.setRawId(raw.getId());
        row.setVersion(version);
        row.setStatus(status);
        row.setFields(json(fields.toMap()));
        row.setIssues(json(issues == null ? List.of() : issues));
        row.setChanges(json(changes));
        row.setOverrides(jsonNullable(overrides));
        row.setManual(jsonNullable(manual));
        row.setRules(json(applied.stream().map(this::ruleJson).toList()));
        row.setRuleVersion("j12-normalize-rules");
        row.setCreatedAt(OffsetDateTime.now());
        row.setUpdatedAt(OffsetDateTime.now());
        versionMapper.insertVersion(row.getId(), row.getOwnerId(), row.getRawId(), row.getVersion(),
                row.getStatus(), row.getFields(), row.getIssues(), row.getChanges(),
                row.getOverrides(), row.getManual(), row.getRules(),
                row.getRuleVersion(), row.getCreatedAt(), row.getUpdatedAt());
        log.info("标准化版本写入: rawId={} version={} fields={}", raw.getId(), version,
                fields.toMap().size());
        return row;
    }

    private Map<String, Object> mergedOf(Map<String, Object> base, Map<String, Object> overrides) {
        Map<String, Object> merged = new LinkedHashMap<>(base);
        merged.putAll(overrides);
        return merged;
    }

    private NormalizationRules.NormalizedFields fromMap(Map<String, Object> m) {
        return new NormalizationRules.NormalizedFields(
                str(m.get("companyName")), str(m.get("domain")), str(m.get("email")),
                str(m.get("contactName")), str(m.get("countryCode")), str(m.get("countryName")),
                str(m.get("companyType")), str(m.get("phone")), str(m.get("website")), str(m.get("label")));
    }

    private Map<String, Object> ruleJson(NormalizationRules.Rule rule) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rule.id());
        m.put("action", rule.action());
        m.put("field", rule.field());
        m.put("from", rule.from());
        m.put("to", rule.to());
        return m;
    }

    /** 对比原始 payload 与规范字段，产出 changes（系统做了什么）。 */
    private List<NormalizationRules.Rule> describeRules(Map<String, Object> raw,
                                                        NormalizationRules.NormalizedFields fields) {
        List<NormalizationRules.Rule> applied = new ArrayList<>();
        applied.add(compare("companyName", "trim_suffix", raw.get("companyName"), fields.companyName()));
        applied.add(compare("domain", "lower_strip_www", raw.get("domain"), fields.domain()));
        applied.add(compare("email", "lower", raw.get("email"), fields.email()));
        applied.add(compare("contactName", "strip_generic_title", raw.get("contactName"), fields.contactName()));
        applied.add(compare("countryCode", "upper", raw.get("countryCode"), fields.countryCode()));
        applied.add(compare("companyType", "normalize_type", raw.get("companyType"), fields.companyType()));
        applied.add(compare("phone", "strip_spaces_dashes", raw.get("phone"), fields.phone()));
        applied.add(compare("website", "lower_strip_protocol", raw.get("website"), fields.website()));
        return applied;
    }

    private NormalizationRules.Rule compare(String field, String action, Object from, Object to) {
        String fromStr = from == null ? "" : String.valueOf(from).trim();
        String toStr = to == null ? "" : String.valueOf(to);
        return new NormalizationRules.Rule(field + "-" + action, action, field, fromStr, toStr);
    }

    private Map<String, Object> parsePayload(String payload) {
        if (payload == null || payload.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(payload,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            log.warn("payload 解析失败，按空 payload 处理: {}", e.getMessage());
            return Map.of();
        }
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
}
