package com.pcb.leadintelligence.settings.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pcb.leadintelligence.ai.provider.AiProviderConfig;
import com.pcb.leadintelligence.ai.provider.AiProviderProbeService;
import com.pcb.leadintelligence.settings.domain.OwnerSetting;
import com.pcb.leadintelligence.settings.mapper.OwnerSettingMapper;
import com.pcb.leadintelligence.settings.mapper.SettingsAuditMapper;
import com.pcb.leadintelligence.settings.web.dto.SettingsView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Owner 设置服务：读取（读时建默认行）、按节保存（乐观锁）、审计、能力状态、历史、AI 测试。
 *
 * <p>设置节与 {@code owner_settings} 的 JSONB 一一对应；保存语义是「读旧值 → 合并携带字段 →
 * 整体写回」，未携带的字段保持不变。审计只记 area/changed/keyVersion，**不记任何凭据**
 * （SECURITY.md「审计关键操作」）。
 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

    /** PRD §11：人工审批不可关闭的两个开关。 */
    private static final String APPROVAL_LOCKED_REASON =
            "PRD §11：每封邮件必须人工审批，两个开关锁定为 true";

    private final OwnerSettingMapper ownerSettingMapper;
    private final SettingsAuditMapper auditMapper;
    private final CredentialVaultService vaultService;
    private final ObjectMapper objectMapper;
    private final AiProviderProbeService providerProbeService;
    private final String dashboardTimeZone;

    public SettingsService(OwnerSettingMapper ownerSettingMapper,
                           SettingsAuditMapper auditMapper,
                           CredentialVaultService vaultService,
                           ObjectMapper objectMapper,
                           AiProviderProbeService providerProbeService,
                           @Value("${app.dashboard.owner-time-zone:UTC}") String dashboardTimeZone) {
        this.ownerSettingMapper = ownerSettingMapper;
        this.auditMapper = auditMapper;
        this.vaultService = vaultService;
        this.objectMapper = objectMapper;
        this.providerProbeService = providerProbeService;
        this.dashboardTimeZone = dashboardTimeZone;
    }

    /** 读取设置；首次读取按节默认值建行（幂等，uk 保证单 owner 单行）。 */
    public OwnerSetting loadOrCreate(Long ownerId) {
        OwnerSetting existing = ownerSettingMapper.findByOwner(ownerId);
        if (existing != null) {
            return existing;
        }
        OwnerSetting created = new OwnerSetting();
        created.setId(IdWorker.getId());
        created.setOwnerId(ownerId);
        created.setVersion(1L);
        created.setGeneral(defaultNode("general"));
        created.setFollowup(defaultNode("followup"));
        created.setAi(defaultNode("ai"));
        ownerSettingMapper.insertDefaults(
                created.getId(), ownerId,
                toJson(created.getGeneral()), toJson(created.getFollowup()), toJson(created.getAi()),
                ownerId);
        log.info("首次读取设置，已按默认值建行 ownerId={}", ownerId);
        return created;
    }

    /**
     * 保存通用设置节（productName）。乐观锁：version 不匹配抛 {@link StaleVersionException}。
     */
    public OwnerSetting saveGeneral(Long ownerId, Long actorId, String requestId,
                                    String productName, long expectedVersion) {
        ObjectNode patch = objectMapper.createObjectNode().put("productName", productName);
        return saveSection(ownerId, actorId, requestId, "general", patch, expectedVersion, null,
                List.of("productName"));
    }

    /**
     * 保存跟进设置节。PRD §11：两个审批开关永远为 true（controller 已以 422 拒绝 false）。
     */
    public OwnerSetting saveFollowup(Long ownerId, Long actorId, String requestId,
                                      FollowupPatch patch, long expectedVersion) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("defaultIntervalDays", patch.defaultIntervalDays());
        node.put("defaultDailyLimit", patch.defaultDailyLimit());
        node.put("autoCreateTasks", patch.autoCreateTasks());
        ObjectNode hours = node.putObject("workingHours");
        hours.put("start", patch.workingHoursStart());
        hours.put("end", patch.workingHoursEnd());
        hours.put("timezone", patch.timezone());
        hours.set("days", objectMapper.valueToTree(patch.workingDays()));
        node.put("requireApprovalTemplates", true);
        node.put("requireApprovalAI", true);
        return saveSection(ownerId, actorId, requestId, "followup", node, expectedVersion, null,
                List.of("defaultIntervalDays", "defaultDailyLimit", "workingHours",
                        "autoCreateTasks"));
    }

    /**
     * 保存 AI 设置节。{@code apiKey} 只写：非空 → 加密保存；null/空 → 不动已存凭据。
     */
    public OwnerSetting saveAi(Long ownerId, Long actorId, String requestId,
                               AiPatch patch, long expectedVersion) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("provider", patch.provider());
        node.put("aiEnabled", !"NONE".equals(patch.provider()));
        if (patch.baseUrl() != null) {
            node.put("baseUrl", patch.baseUrl());
        }
        if (patch.model() != null) {
            node.put("model", patch.model());
        }
        node.put("temperature", patch.temperature());
        node.put("maxTokens", patch.maxTokens());
        node.put("maxDailyRuns", patch.maxDailyRuns());
        return saveSection(ownerId, actorId, requestId, "ai", node, expectedVersion, patch.apiKey(),
                List.of("provider", "baseUrl", "model", "temperature", "maxTokens", "maxDailyRuns"));
    }

    /** 通用节保存入口（也供测试与后续任务复用）。 */
    public OwnerSetting saveSection(Long ownerId, Long actorId, String requestId,
                                    String area, JsonNode patch, long expectedVersion,
                                    String apiKey, List<String> changed) {
        OwnerSetting current = loadOrCreate(ownerId);
        ObjectNode merged = mergeSection(currentSection(current, area), patch);

        String apiKeyHintBefore = currentApiKeyHint(ownerId);
        if (apiKey != null && !apiKey.isBlank()) {
            // 只写：保存后 hint 由密文对应明文生成；审计只记「已轮换」，不记值。
            vaultService.store(ownerId, CredentialVaultService.SCOPE_AI,
                    CredentialVaultService.REFERENCE_API_KEY, apiKey);
        }
        String apiKeyHintAfter = currentApiKeyHint(ownerId);

        int updated = writeAtVersion(ownerId, expectedVersion, merged, area, actorId);
        if (updated == 0) {
            throw new StaleVersionException(loadOrCreate(ownerId).getVersion());
        }

        OwnerSetting saved = ownerSettingMapper.findByOwner(ownerId);
        recordAudit(ownerId, actorId, requestId, "settings-save", area, changed,
                apiKeyHintBefore, apiKeyHintAfter, saved.getVersion());
        log.info("设置已保存 ownerId={} area={} version={}（审计已记录，无凭据内容）",
                ownerId, area, saved.getVersion());
        return saved;
    }

    /**
     * AI 连接测试（{@code POST /settings/ai/test}，J21 起为**真实探测**）。
     *
     * <p>状态区分：{@code NOT_CONFIGURED}（供应商/地址/密钥/模型缺失）、{@code CONNECTED}
     * （供应商接受了这次最小请求）、{@code AUTH_FAILED}（401/403，换密钥才能恢复）、
     * {@code TIMEOUT}（超出读取超时）、{@code UNREACHABLE}（DNS/连接/5xx/坏响应）。
     * 结果写入 {@code ai.lastTest}（显示元数据，不参与乐观锁），审计只记状态，不记凭据。
     */
    public SettingsView.AiTestResult testAi(Long ownerId, Long actorId, String requestId) {
        OwnerSetting setting = loadOrCreate(ownerId);
        AiProviderProbeService.ProbeResult probe = providerProbeService.probe(buildRuntimeConfig(setting, ownerId));
        SettingsView.AiTestResult result =
                new SettingsView.AiTestResult(Instant.now().toEpochMilli(), probe.status(), probe.message());
        ObjectNode aiNode = ((ObjectNode) setting.getAi().deepCopy());
        aiNode.set("lastTest", objectMapper.valueToTree(result));
        ownerSettingMapper.updateAi(ownerId, toJson(aiNode));
        recordAudit(ownerId, actorId, requestId, "settings-ai-test", "ai-test",
                List.of("lastTest"), null, null, 0L);
        log.info("AI 连接测试 ownerId={} status={}（无凭据/无 prompt 日志）", ownerId, probe.status());
        return result;
    }

    /** AI 调用所需的运行时配置；凭据在这里解密，调用方用完即弃，不得缓存。 */
    public AiProviderConfig runtimeConfig(Long ownerId) {
        return buildRuntimeConfig(loadOrCreate(ownerId), ownerId);
    }

    /** 是否具备发起 AI 调用的条件（仿真供应商免凭据）。 */
    public boolean aiReadyForCalls(Long ownerId) {
        AiProviderConfig config = runtimeConfig(ownerId);
        return config.isDemo() || config.isExternallyCallable();
    }

    /** Owner 时区（AI 每日额度按本地零点切分）；未设置时回落到 Dashboard 的部署时区。 */
    public String ownerTimeZone(Long ownerId) {
        JsonNode followup = loadOrCreate(ownerId).getFollowup();
        JsonNode hours = followup != null && followup.has("workingHours") ? followup.get("workingHours") : null;
        String timeZone = hours != null && hours.has("timezone") && !hours.get("timezone").isNull()
                ? hours.get("timezone").asText() : null;
        return timeZone == null || timeZone.isBlank() ? dashboardTimeZone : timeZone;
    }

    /** 能力状态：enabled=Owner 显式开启，available=供应商与凭据就绪。 */
    public List<SettingsView.CapabilityState> capabilityStates(Long ownerId) {
        OwnerSetting setting = loadOrCreate(ownerId);
        JsonNode ai = setting.getAi();
        boolean aiEnabled = isEnabled(ai, "aiEnabled");
        String provider = text(ai, "provider", "NONE");
        String baseUrl = text(ai, "baseUrl", null);
        String model = text(ai, "model", null);
        boolean apiKeyReady = vaultService.isConfigured(ownerId, CredentialVaultService.SCOPE_AI,
                CredentialVaultService.REFERENCE_API_KEY);
        boolean demo = "DEMO_FIXTURE".equals(provider);
        boolean externallyComplete = !"NONE".equals(provider) && !demo && apiKeyReady
                && baseUrl != null && !baseUrl.isBlank() && model != null && !model.isBlank();
        boolean available = demo || externallyComplete;
        String state;
        if ("NONE".equals(provider)) {
            state = "disabled";
        } else if (available) {
            state = "ready";
        } else if (!apiKeyReady && !demo) {
            state = "needs-credential";
        } else {
            state = "needs-provider";
        }
        List<SettingsView.CapabilityState> states = new ArrayList<>();
        states.add(new SettingsView.CapabilityState("ai", state, aiEnabled, available));
        return states;
    }

    private AiProviderConfig buildRuntimeConfig(OwnerSetting setting, Long ownerId) {
        JsonNode ai = setting.getAi();
        String provider = text(ai, "provider", "NONE");
        String baseUrl = text(ai, "baseUrl", null);
        String model = text(ai, "model", null);
        double temperature = ai != null && ai.has("temperature") ? ai.get("temperature").asDouble() : 0.2;
        int maxTokens = text(ai, "maxTokens", 1024);
        // 仿真供应商不需要密钥；外部供应商才解密（凭据只为构请求头存在于内存）。
        String apiKey = "DEMO_FIXTURE".equals(provider) || "NONE".equals(provider)
                ? null
                : vaultService.reveal(ownerId, CredentialVaultService.SCOPE_AI,
                CredentialVaultService.REFERENCE_API_KEY);
        return new AiProviderConfig(provider, baseUrl, apiKey, model, temperature, maxTokens);
    }

    /** 组装完整视图（GET /settings 与保存响应共用）。 */
    public SettingsView view(Long ownerId) {
        OwnerSetting setting = loadOrCreate(ownerId);
        return new SettingsView(
                setting.getVersion(),
                toGeneralView(setting.getGeneral()),
                toFollowupView(setting.getFollowup()),
                toAiView(ownerId, setting.getAi()),
                history(ownerId),
                capabilityStates(ownerId));
    }

    /** 设置历史（最近 15 条，audit_events settings 实体；仅元数据）。 */
    public List<SettingsView.HistoryEntry> history(Long ownerId) {
        return auditMapper.recentSettings(ownerId, 15).stream()
                .map(SettingsService::toHistoryEntry)
                .toList();
    }

    private static SettingsView.HistoryEntry toHistoryEntry(
            com.pcb.leadintelligence.crm.domain.AuditEvent event) {
        Map<?, ?> after = event.getAfterData() instanceof Map<?, ?> map ? map : Map.of();
        Object version = after.get("version");
        Object area = after.get("area");
        return new SettingsView.HistoryEntry(
                event.getOccurredAt() == null ? 0L : event.getOccurredAt().toEpochMilli(),
                area == null ? "" : String.valueOf(area),
                event.getAction() == null ? "" : event.getAction(),
                event.getActorId() == null ? "" : String.valueOf(event.getActorId()),
                version instanceof Number number ? number.longValue() : 0L);
    }

    private SettingsView.GeneralView toGeneralView(JsonNode node) {
        String productName = node != null && node.has("productName") ? node.get("productName").asText() : null;
        return new SettingsView.GeneralView(productName);
    }

    private SettingsView.FollowupView toFollowupView(JsonNode node) {
        JsonNode hours = node != null && node.has("workingHours") ? node.get("workingHours") : null;
        List<Integer> days = new ArrayList<>();
        if (hours != null && hours.has("days")) {
            hours.get("days").forEach(d -> days.add(d.asInt()));
        }
        return new SettingsView.FollowupView(
                text(node, "defaultIntervalDays", 7),
                text(node, "defaultDailyLimit", 20),
                new SettingsView.WorkingHours(
                        hours != null && hours.has("start") ? hours.get("start").asText() : null,
                        hours != null && hours.has("end") ? hours.get("end").asText() : null,
                        days,
                        hours != null && hours.has("timezone") ? hours.get("timezone").asText() : null),
                bool(node, "autoCreateTasks", true),
                bool(node, "requireApprovalTemplates", true),
                bool(node, "requireApprovalAI", true),
                APPROVAL_LOCKED_REASON);
    }

    /** AI 设置节视图（供 AI 工作台元信息复用；凭据只含脱敏 hint）。 */
    public SettingsView.AiView aiView(Long ownerId) {
        OwnerSetting setting = loadOrCreate(ownerId);
        return toAiView(ownerId, setting.getAi());
    }

    private SettingsView.AiView toAiView(Long ownerId, JsonNode node) {
        JsonNode lastTest = node != null && node.has("lastTest") ? node.get("lastTest") : null;
        return new SettingsView.AiView(
                text(node, "provider", "NONE"),
                node != null && node.has("baseUrl") && !node.get("baseUrl").isNull()
                        ? node.get("baseUrl").asText() : null,
                currentApiKeyHint(ownerId),
                text(node, "model", null),
                node != null && node.has("temperature") ? node.get("temperature").asDouble() : 0.2,
                text(node, "maxTokens", 1024),
                text(node, "maxDailyRuns", 50),
                text(node, "dataSharing", "private"),
                text(node, "promptVersion", "1"),
                lastTest == null ? null : new SettingsView.AiTestResult(
                        lastTest.has("at") ? lastTest.get("at").asLong() : 0L,
                        lastTest.has("status") ? lastTest.get("status").asText() : null,
                        lastTest.has("message") ? lastTest.get("message").asText() : null));
    }

    /** 节合并：以旧值为底，只覆盖携带的键（null 值键移除）。 */
    private ObjectNode mergeSection(JsonNode oldNode, JsonNode patch) {
        ObjectNode base = objectMapper.createObjectNode();
        if (oldNode != null && oldNode.isObject()) {
            oldNode.fields().forEachRemaining(e -> base.set(e.getKey(), e.getValue()));
        }
        if (patch == null || !patch.isObject()) {
            return base;
        }
        patch.fields().forEachRemaining(entry -> {
            if (entry.getValue() == null || entry.getValue().isNull()) {
                base.remove(entry.getKey());
            } else {
                base.set(entry.getKey(), entry.getValue());
            }
        });
        return base;
    }

    private JsonNode currentSection(OwnerSetting setting, String area) {
        return switch (area) {
            case "general" -> setting.getGeneral();
            case "followup" -> setting.getFollowup();
            case "ai" -> setting.getAi();
            default -> objectMapper.createObjectNode();
        };
    }

    private int writeAtVersion(Long ownerId, long expectedVersion, ObjectNode merged,
                               String area, Long actorId) {
        OwnerSetting current = loadOrCreate(ownerId);
        return ownerSettingMapper.saveAtVersion(ownerId, expectedVersion,
                toJson(mergeSection(current.getGeneral(), area.equals("general") ? merged : null)),
                toJson(mergeSection(current.getFollowup(), area.equals("followup") ? merged : null)),
                toJson(mergeSection(current.getAi(), area.equals("ai") ? merged : null)),
                actorId);
    }

    private String currentApiKeyHint(Long ownerId) {
        return vaultService.maskedHint(ownerId, CredentialVaultService.SCOPE_AI,
                CredentialVaultService.REFERENCE_API_KEY);
    }

    private void recordAudit(Long ownerId, Long actorId, String requestId, String action,
                             String area, List<String> changed, String hintBefore,
                             String hintAfter, long version) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("area", area);
        after.put("changed", changed);
        after.put("version", version);
        after.put("apiKeyRotated", hintAfter != null && !hintAfter.equals(hintBefore));
        after.put("keyVersion", vaultService.currentKeyVersion(ownerId, CredentialVaultService.SCOPE_AI,
                CredentialVaultService.REFERENCE_API_KEY));
        auditMapper.insert(IdWorker.getId(), ownerId, action, actorId,
                requestId, "{}", toJson(after), Instant.now());
    }

    private JsonNode defaultNode(String area) {
        ObjectNode node = objectMapper.createObjectNode();
        switch (area) {
            case "general" -> node.put("productName", "PCB Lead Intelligence");
            case "followup" -> node.put("defaultIntervalDays", 7)
                    .put("defaultDailyLimit", 20)
                    .put("autoCreateTasks", true)
                    .put("requireApprovalTemplates", true)
                    .put("requireApprovalAI", true)
                    .putObject("workingHours")
                    .put("start", "09:00")
                    .put("end", "18:00")
                    .put("timezone", "Asia/Shanghai")
                    .set("days", objectMapper.valueToTree(List.of(1, 2, 3, 4, 5)));
            case "ai" -> node.put("provider", "NONE")
                    .put("aiEnabled", false)
                    .put("autoReply", false)
                    .put("draftMode", "off")
                    .put("model", "gpt-4o-mini")
                    .put("pollInterval", 15)
                    .put("maxTokens", 1024)
                    .put("temperature", 0.2)
                    .put("maxDailyRuns", 50)
                    .put("dataSharing", "private")
                    .put("promptVersion", "1");
            default -> {
            }
        }
        return node;
    }

    private boolean isEnabled(JsonNode aiNode, String field) {
        return aiNode != null && aiNode.has(field) && aiNode.get(field).asBoolean(false);
    }

    private int text(JsonNode node, String field, int defaultValue) {
        return node != null && node.has(field) && !node.get(field).isNull()
                ? node.get(field).asInt() : defaultValue;
    }

    private String text(JsonNode node, String field, String defaultValue) {
        return node != null && node.has(field) && !node.get(field).isNull()
                ? node.get(field).asText() : defaultValue;
    }

    private boolean bool(JsonNode node, String field, boolean defaultValue) {
        return node != null && node.has(field) && !node.get(field).isNull()
                ? node.get(field).asBoolean() : defaultValue;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize audit payload", ex);
        }
    }

    /** 乐观锁冲突：controller 转 409 STALE_VERSION。 */
    public static class StaleVersionException extends RuntimeException {
        private final long currentVersion;

        public StaleVersionException(long currentVersion) {
            super("Settings version mismatch");
            this.currentVersion = currentVersion;
        }

        public long currentVersion() {
            return currentVersion;
        }
    }

    /** 跟进设置节保存载荷（controller 校验后传入）。 */
    public record FollowupPatch(int defaultIntervalDays, int defaultDailyLimit,
                                boolean autoCreateTasks, String workingHoursStart,
                                String workingHoursEnd, String timezone,
                                List<Integer> workingDays) {}

    /** AI 设置节保存载荷（apiKey 只写）。 */
    public record AiPatch(String provider, String baseUrl, String apiKey, String model,
                          double temperature, int maxTokens, int maxDailyRuns) {}
}
