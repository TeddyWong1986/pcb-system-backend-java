package com.pcb.leadintelligence.leadgen.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.leadgen.domain.LeadSource;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceConfigRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceEnabledRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceTestResponse;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SourceView;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.mapper.LeadSourceMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.settings.security.CredentialCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 数据源配置服务（API-07.01，DATA-SOURCE.md §2）。
 *
 * <p>能力标签（IMPLEMENTED/CONFIGURED/CONNECTED/VERIFIED/NOT_CONFIGURED/BLOCKED）
 * 由「配置 + 试连/运行证据」推导，不落库：
 * <ul>
 *   <li>没有配置行 → NOT_CONFIGURED（未接入）；</li>
 *   <li>配置行存在但代码未实现接入 → CONFIGURED（已配置）；</li>
 *   <li>已实现接入且试连通过 → IMPLEMENTED（可直接使用）；已实现但从未试连 → CONNECTED；</li>
 *   <li>试连失败 / 凭据缺失 → BLOCKED（原因写进 reason，不允许把「未接入真实供应商」
 *       标成已可用）；</li>
 *   <li>VERIFIED 只由「真实供应商授权 + 首轮真实运行产出」背书，本轮无供应商授权，
 *       永不推导为 VERIFIED（证据边界）。</li>
 * </ul>
 *
 * <p>凭据只写不回显：写入走 {@link CredentialCipher} 加密，读取只回末 4 位 hint。
 */
@Service
public class SourceService {

    private static final Logger log = LoggerFactory.getLogger(SourceService.class);

    /** 代码里已实现接入的来源（provider）：只有仿真上游。真实供应商（google/linkedin…）
     *  本轮无授权，代码未实现，标 CONFIGURED 而不是 IMPLEMENTED。 */
    private static final Set<String> IMPLEMENTED_PROVIDERS = Set.of("mock");

    private final LeadSourceMapper sourceMapper;
    private final CrawlTaskMapper taskMapper;
    private final CredentialCipher cipher;
    private final ObjectMapper objectMapper;

    public SourceService(LeadSourceMapper sourceMapper,
                         CrawlTaskMapper taskMapper,
                         CredentialCipher cipher,
                         ObjectMapper objectMapper) {
        this.sourceMapper = sourceMapper;
        this.taskMapper = taskMapper;
        this.cipher = cipher;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    /** 分页读取（数据源页与 Lead Generation 来源选择共用，一条查询 + 一条来源计数）。 */
    @Transactional(readOnly = true)
    public List<SourceView> list(long ownerId, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        List<LeadSource> rows = sourceMapper.findPageByOwner(ownerId, size, offset);
        Map<String, Long> taskCounts = taskCounts(ownerId);
        return rows.stream().map(row -> toView(row, taskCounts)).toList();
    }

    @Transactional(readOnly = true)
    public SourceView get(long ownerId, long id) {
        LeadSource row = sourceMapper.findByOwnerAndId(ownerId, id);
        if (row == null) {
            return null;
        }
        return toView(row, taskCounts(ownerId));
    }

    /**
     * 来源能力映射（{@code type → capability}），供 Analytics 报表复用它推导规则，
     * 避免报表页另写一套「能力」判断。
     *
     * <p>一条查询；{@code type} 大写后作为键（与 {@code companies.source} 的枚举值一致），
     * 同类型多行时取第一行（来源页按名称排序，结果稳定）。
     */
    @Transactional(readOnly = true)
    public Map<String, String> capabilitiesByType(long ownerId) {
        Map<String, String> capabilities = new HashMap<>();
        for (LeadSource row : sourceMapper.findAllByOwner(ownerId)) {
            String[] reason = new String[1];
            capabilities.putIfAbsent(row.getType().trim().toUpperCase(java.util.Locale.ROOT),
                    deriveCapability(row, reason));
        }
        return capabilities;
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    @Transactional
    public SourceView create(long ownerId, SourceConfigRequest request) {
        LeadSource row = new LeadSource();
        row.setId(nextId());
        row.setOwnerId(ownerId);
        row.setName(requireName(request.name()));
        row.setType(requireType(request.type()));
        row.setProvider(request.provider());
        row.setLicense(request.license());
        row.setScope(toScopeJson(request.scope()));
        row.setNote(request.note());
        row.setRateLimit(request.rateLimit());
        applyCredential(row, request.credential());
        row.setEnabled(true);
        sourceMapper.insert(row);
        log.info("数据源已创建 owner={} id={} name={} type={}", ownerId, row.getId(), row.getName(), row.getType());
        return toView(row, taskCounts(ownerId));
    }

    /** 保存配置（upsert）：不存在则创建；{@code credential} 为空时保留已存凭据（只写不回显口径）。 */
    @Transactional
    public SourceView saveConfig(long ownerId, long id, SourceConfigRequest request) {
        LeadSource row = sourceMapper.findByOwnerAndId(ownerId, id);
        if (row == null) {
            return create(ownerId, request);
        }
        return update(ownerId, id, request);
    }

    /** 更新配置；{@code credential} 为空时保留已存凭据（只写不回显口径）。 */
    @Transactional
    public SourceView update(long ownerId, long id, SourceConfigRequest request) {
        LeadSource row = sourceMapper.findByOwnerAndId(ownerId, id);
        if (row == null) {
            return null;
        }
        if (request.name() != null && !request.name().isBlank()) {
            row.setName(requireName(request.name()));
        }
        if (request.type() != null && !request.type().isBlank()) {
            row.setType(requireType(request.type()));
        }
        if (request.provider() != null) {
            row.setProvider(request.provider());
        }
        if (request.license() != null) {
            row.setLicense(request.license());
        }
        if (request.scope() != null) {
            row.setScope(toScopeJson(request.scope()));
        }
        if (request.note() != null) {
            row.setNote(request.note());
        }
        if (request.rateLimit() != null) {
            row.setRateLimit(request.rateLimit());
        }
        applyCredential(row, request.credential());
        sourceMapper.updateById(row);
        log.info("数据源已更新 owner={} id={}", ownerId, id);
        return toView(row, taskCounts(ownerId));
    }

    @Transactional
    public SourceView setEnabled(long ownerId, long id, SourceEnabledRequest request) {
        LeadSource row = sourceMapper.findByOwnerAndId(ownerId, id);
        if (row == null) {
            return null;
        }
        row.setEnabled(request.enabled());
        sourceMapper.updateById(row);
        log.info("数据源启停 owner={} id={} enabled={}", ownerId, id, request.enabled());
        return toView(row, taskCounts(ownerId));
    }

    /**
     * 试连（API-07.01）：只写状态与计数，不回显凭据。
     *
     * <p>本轮只有仿真上游（provider=mock）可连通；真实供应商标 BLOCKED——
     * 「未接入真实供应商」不允许被标成已可用（DATA-SOURCE.md §2 证据边界）。
     */
    @Transactional
    public SourceTestResponse testConnection(long ownerId, long id) {
        LeadSource row = sourceMapper.findByOwnerAndId(ownerId, id);
        if (row == null) {
            return null;
        }
        boolean ok = IMPLEMENTED_PROVIDERS.contains(lower(row.getProvider()));
        String message = ok
                ? "仿真上游连通（本轮无真实供应商授权）"
                : "未接入真实供应商：本轮无供应商授权，标 BLOCKED 而非已可用";
        OffsetDateTime now = OffsetDateTime.now();
        row.setLastTestAt(now);
        row.setLastTestResult(ok ? "OK" : "FAIL");
        row.setLastTestMessage(truncate(message, 255));
        sourceMapper.updateById(row);
        log.info("数据源试连 owner={} id={} ok={}", ownerId, id, ok);
        return new SourceTestResponse(ok, message, now);
    }

    // ------------------------------------------------------------------
    // 能力推导（DATA-SOURCE.md §2）
    // ------------------------------------------------------------------

    /**
     * 推导能力标签。规则见类注释；reason 写「为什么不可用/为什么还没验证」，
     * 允许为 null（可直接使用时）。
     */
    static String deriveCapability(LeadSource row, String reasonOut[]) {
        if (row == null) {
            reasonOut[0] = "未接入：请先在数据源页配置";
            return "NOT_CONFIGURED";
        }
        String provider = lower(row.getProvider());
        boolean implemented = IMPLEMENTED_PROVIDERS.contains(provider);
        if ("FAIL".equals(row.getLastTestResult())) {
            reasonOut[0] = "试连失败：" + defaultText(row.getLastTestMessage(), "上游不可达或凭据无效");
            return "BLOCKED";
        }
        if (!implemented) {
            reasonOut[0] = "已配置，代码尚未实现接入（本轮无供应商授权）";
            return "CONFIGURED";
        }
        if ("OK".equals(row.getLastTestResult())) {
            reasonOut[0] = null;
            return "IMPLEMENTED";
        }
        reasonOut[0] = "已配置，未试连";
        return "CONNECTED";
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private SourceView toView(LeadSource row, Map<String, Long> taskCounts) {
        String[] reason = new String[1];
        String capability = deriveCapability(row, reason);
        return new SourceView(
                row.getId(),
                row.getName(),
                row.getType(),
                capability,
                row.getProvider(),
                row.getLicense(),
                row.getCredentialHint(),
                row.getRateLimit(),
                fromScopeJson(row.getScope()),
                row.getNote(),
                Boolean.TRUE.equals(row.getEnabled()),
                row.getLastTestAt(),
                row.getLastTestResult(),
                row.getLastTestMessage(),
                reason[0],
                row.getLastRunAt(),
                row.getLastRunStatus(),
                taskCounts.getOrDefault(row.getType(), 0L));
    }

    /** 来源任务数：一条 GROUP BY 查询，不逐来源回查。 */
    private Map<String, Long> taskCounts(long ownerId) {
        Map<String, Long> counts = new HashMap<>();
        for (CrawlTaskMapper.SourceCount row : taskMapper.countBySourceForOwner(ownerId)) {
            counts.put(row.getSourceType(), row.getTotal());
        }
        return counts;
    }

    private void applyCredential(LeadSource row, String credential) {
        if (credential == null || credential.isBlank()) {
            return;
        }
        row.setCredentialCipher(cipher.encrypt(credential));
        row.setCredentialHint(cipher.maskedHint(credential));
    }

    private String toScopeJson(Object scope) {
        if (scope == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(scope);
        } catch (Exception e) {
            throw new IllegalArgumentException("scope 必须是 JSON 对象", e);
        }
    }

    private Object fromScopeJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return json;
        }
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "name 不能为空");
        }
        return name.trim();
    }

    private static String requireType(String type) {
        if (type == null || type.isBlank()) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "type 不能为空");
        }
        return type.trim();
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase();
    }

    private static String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
