package com.pcb.leadintelligence.settings;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.settings.mapper.CredentialVaultMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J10 设置与凭据保护端点的端到端证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖 J10 完成标准：响应/日志/导出均不含测试明文凭据；跨 Owner 正确拒绝；
 * 乐观锁 409；审批开关 422；脱敏 hint；能力状态；AI 测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SettingsEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j10_settings_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "settings-a@example.invalid";
    private static final String OWNER_B_EMAIL = "settings-b@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String SECRET_API_KEY = "sk-test-1234567890abcdef";

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.auth.cookies.secure", () -> "false");
        registry.add("app.auth.login-limit.max-attempts", () -> "3");
        registry.add("app.auth.login-limit.window", () -> "15m");
        registry.add("app.auth.login-limit.block", () -> "15m");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private AuthSessionMapper authSessionMapper;

    @Autowired
    private CredentialVaultMapper vaultMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        vaultMapper.delete(null);
    }

    @Test
    void getSettingsReturnsDefaultsWithoutAnyCredential() throws Exception {
        String token = login(OWNER_A_EMAIL);

        MvcResult result = getSettings(token);
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("version").asLong()).isEqualTo(1L);
        assertThat(data.path("general").path("productName").asText())
                .isEqualTo("PCB Lead Intelligence");
        assertThat(data.path("followup").path("defaultIntervalDays").asInt()).isEqualTo(7);
        assertThat(data.path("followup").path("requireApprovalTemplates").asBoolean()).isTrue();
        assertThat(data.path("followup").path("requireApprovalAI").asBoolean()).isTrue();
        assertThat(data.path("followup").path("approvalLocked").asText()).contains("PRD §11");
        assertThat(data.path("ai").path("provider").asText()).isEqualTo("NONE");
        assertThat(data.path("ai").path("apiKeyHint").isNull()).isTrue();
        assertThat(data.path("history").size()).isEqualTo(0);
        // 未配置能力：UI 显示原因（disabled）。
        JsonNode states = data.path("capabilityStates");
        assertThat(states.size()).isEqualTo(1);
        assertThat(states.get(0).path("state").asText()).isEqualTo("disabled");
    }

    @Test
    void savingApiKeyIsWriteOnlyAndNeverEchoed() throws Exception {
        String token = login(OWNER_A_EMAIL);

        MvcResult result = putAi(token, 1L, "{\"provider\":\"OPENAI_COMPATIBLE\","
                + "\"temperature\":0.3,\"maxTokens\":512,\"maxDailyRuns\":10,"
                + "\"apiKey\":\"" + SECRET_API_KEY + "\"}");
        assertThat(statusOf(result)).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 完成标准：响应不含测试明文凭据。
        assertThat(body).doesNotContain(SECRET_API_KEY);
        JsonNode data = json(result).path("data");
        assertThat(data.path("ai").path("apiKeyHint").asText()).isEqualTo("••••cdef");
        assertThat(data.path("ai").path("provider").asText()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(data.path("version").asLong()).isEqualTo(2L);

        // 脱敏 hint 可读，明文不可；能力状态提示还缺供应商地址/模型（J21 起的四态口径）。
        MvcResult again = getSettings(token);
        assertThat(json(again).path("data").path("ai").path("apiKeyHint").asText())
                .isEqualTo("••••cdef");
        assertThat(json(again).path("data").path("capabilityStates").get(0).path("state").asText())
                .isEqualTo("needs-provider");

        // 轮换：新 key 覆盖，hint 更新，旧明文永不出现在任何响应。
        MvcResult rotated = putAi(token, 2L, "{\"provider\":\"OPENAI_COMPATIBLE\","
                + "\"temperature\":0.3,\"maxTokens\":512,\"maxDailyRuns\":10,"
                + "\"apiKey\":\"sk-rotated-9876543210zyxw\"}");
        assertThat(statusOf(rotated)).isEqualTo(200);
        assertThat(rotated.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(SECRET_API_KEY).doesNotContain("sk-rotated-9876543210zyxw");
        assertThat(json(rotated).path("data").path("ai").path("apiKeyHint").asText())
                .isEqualTo("••••zyxw");
    }

    @Test
    void blankApiKeyKeepsStoredCredential() throws Exception {
        String token = login(OWNER_A_EMAIL);
        putAi(token, 1L, "{\"provider\":\"OPENAI_COMPATIBLE\",\"temperature\":0.3,"
                + "\"maxTokens\":512,\"maxDailyRuns\":10,\"apiKey\":\"" + SECRET_API_KEY + "\"}");
        MvcResult keep = putAi(token, 2L, "{\"provider\":\"OPENAI_COMPATIBLE\",\"temperature\":0.4,"
                + "\"maxTokens\":512,\"maxDailyRuns\":10}");
        assertThat(statusOf(keep)).isEqualTo(200);
        assertThat(json(keep).path("data").path("ai").path("apiKeyHint").asText())
                .isEqualTo("••••cdef");
    }

    @Test
    void approvalSwitchesCannotBeDisabled() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = putFollowup(token, 1L, "{\"version\":1,\"defaultIntervalDays\":3,"
                + "\"defaultDailyLimit\":10,\"autoCreateTasks\":false,"
                + "\"workingHours\":{\"start\":\"08:00\",\"end\":\"17:00\",\"days\":[1,2,3,4,5],"
                + "\"timezone\":\"Asia/Shanghai\"},\"requireApprovalTemplates\":false}");
        assertThat(statusOf(result)).isEqualTo(422);
        assertThat(json(result).path("code").asInt()).isEqualTo(422);
    }

    @Test
    void followupSaveMergesAndVersionBumps() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = putFollowup(token, 1L, "{\"version\":1,\"defaultIntervalDays\":3,"
                + "\"defaultDailyLimit\":10,\"autoCreateTasks\":true,"
                + "\"workingHours\":{\"start\":\"08:00\",\"end\":\"17:00\",\"days\":[1,2,3,4],"
                + "\"timezone\":\"Asia/Shanghai\"}}");
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("version").asLong()).isEqualTo(2L);
        assertThat(data.path("followup").path("defaultIntervalDays").asInt()).isEqualTo(3);
        assertThat(data.path("followup").path("workingHours").path("days").size()).isEqualTo(4);
        assertThat(data.path("followup").path("requireApprovalTemplates").asBoolean()).isTrue();

        // 乐观锁：旧 version → 409。
        MvcResult stale = putFollowup(token, 1L, "{\"version\":1,\"defaultIntervalDays\":5,"
                + "\"defaultDailyLimit\":10,\"autoCreateTasks\":true,"
                + "\"workingHours\":{\"start\":\"08:00\",\"end\":\"17:00\",\"days\":[1,2,3,4,5],"
                + "\"timezone\":\"Asia/Shanghai\"}}");
        assertThat(statusOf(stale)).isEqualTo(409);
        assertThat(json(stale).path("code").asInt()).isEqualTo(409);
    }

    @Test
    void generalSaveBumpsVersionAndHistoryRecordsArea() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = putGeneral(token, 1L, "{\"version\":1,\"productName\":\"My PCB\"}");
        assertThat(statusOf(result)).isEqualTo(200);
        assertThat(json(result).path("data").path("version").asLong()).isEqualTo(2L);
        assertThat(json(result).path("data").path("general").path("productName").asText())
                .isEqualTo("My PCB");

        MvcResult view = getSettings(token);
        JsonNode history = json(view).path("data").path("history");
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0).path("area").asText()).isEqualTo("general");
    }

    @Test
    void aiTestDistinguishesConfigurationFromRealConnectivity() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult before = postAiTest(token);
        assertThat(statusOf(before)).isEqualTo(200);
        assertThat(json(before).path("data").path("status").asText()).isEqualTo("NOT_CONFIGURED");

        // J21：配置齐全但地址/模型缺失仍是「未配置」，不会冒充已连接。
        putAi(token, 1L, "{\"provider\":\"OPENAI_COMPATIBLE\",\"temperature\":0.3,"
                + "\"maxTokens\":512,\"maxDailyRuns\":10,\"apiKey\":\"" + SECRET_API_KEY + "\"}");
        MvcResult incomplete = postAiTest(token);
        assertThat(json(incomplete).path("data").path("status").asText()).isEqualTo("NOT_CONFIGURED");
        assertThat(json(incomplete).path("data").path("message").asText()).contains("baseUrl");

        // 本地仿真供应商不联网，探测为 CONNECTED（供方接通程度=配置态/本地验证）。
        MvcResult savedDemo = putAi(token, 2L, "{\"provider\":\"DEMO_FIXTURE\",\"temperature\":0.3,"
                + "\"maxTokens\":512,\"maxDailyRuns\":10}");
        assertThat(statusOf(savedDemo)).isEqualTo(200);
        MvcResult after = postAiTest(token);
        assertThat(json(after).path("data").path("status").asText()).isEqualTo("CONNECTED");
        // lastTest 落库到 ai 节（显示元数据），凭据 hint 仍不出现明文。
        assertThat(json(getSettings(token)).path("data").path("ai").path("lastTest")
                .path("status").asText()).isEqualTo("CONNECTED");
        assertThat(json(getSettings(token)).path("data").path("ai").path("apiKeyHint").asText())
                .doesNotContain(SECRET_API_KEY);
    }

    @Test
    void credentialsAreIsolatedPerOwner() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        String tokenB = login(OWNER_B_EMAIL);

        putAi(tokenA, 1L, "{\"provider\":\"OPENAI_COMPATIBLE\",\"temperature\":0.3,"
                + "\"maxTokens\":512,\"maxDailyRuns\":10,\"apiKey\":\"" + SECRET_API_KEY + "\"}");

        // Owner B 看不到 A 的凭据 hint，也读不到 A 的设置。
        MvcResult b = getSettings(tokenB);
        assertThat(statusOf(b)).isEqualTo(200);
        assertThat(json(b).path("data").path("ai").path("apiKeyHint").isNull()).isTrue();
        assertThat(b.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(SECRET_API_KEY);
        assertThat(json(b).path("data").path("version").asLong()).isEqualTo(1L);

        // Owner A 的 hint 完好。
        assertThat(json(getSettings(tokenA)).path("data").path("ai").path("apiKeyHint").asText())
                .isEqualTo("••••cdef");
    }

    @Test
    void unauthenticatedAccessIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/settings")).andReturn();
        assertThat(statusOf(result)).isEqualTo(401);
    }

    // ------------------------------------------------------------ helpers

    private MvcResult getSettings(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/settings")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private MvcResult putGeneral(String token, long version, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/settings/general")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private MvcResult putFollowup(String token, long version, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/settings/followup")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private MvcResult putAi(String token, long version, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/settings/ai")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withVersion(body, version)))
                .andReturn();
    }

    private MvcResult postAiTest(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/settings/ai/test")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    /** PUT /settings/ai 的乐观锁版本号在请求体里（其他节测试体自带 version），统一注入。 */
    private static String withVersion(String body, long version) {
        int close = body.lastIndexOf('}');
        return body.substring(0, close) + ",\"version\":" + version + "}";
    }

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return json(result).path("data").path("accessToken").asText();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private int statusOf(MvcResult result) {
        return result.getResponse().getStatus();
    }

    @BeforeEach
    void seedOwners() {
        seedOwner(OWNER_A_EMAIL);
        seedOwner(OWNER_B_EMAIL);
    }

    private void seedOwner(String email) {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(email);
        account.setNormalizedEmail(email);
        account.setDisplayName(email.substring(0, email.indexOf('@')));
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
    }
}
