package com.pcb.leadintelligence.ai;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * J21 AI 工作台端到端证据（真实 PostgreSQL + 真实 HTTP 上游桩）。
 *
 * <p>三条要证明的事：
 * <ol>
 *   <li>未配置 / 凭据被拒 / 超时 / 非法输出是**不同**的状态码与错误键，且都落在运行台账；</li>
 *   <li>本地仿真供应商能跑完整往返：分析 → 分数 → 建议等级 → 人工应用（审计）；</li>
 *   <li>额度按尝试计；凭据不出现在任何响应里。</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AiWorkspaceIntegrationTest {

    private static final String DB_NAME = "pcb_j21_ai_" + System.nanoTime();
    private static final String PASSWORD = "correct horse battery staple";
    private static final String CSRF = "test-csrf-token-value-0123456789";
    private static final String API_KEY = "sk-j21-secret-000000000000";

    private static HttpServer stub;
    private static final AtomicLong OWNER_SEQ = new AtomicLong(1000);

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/auth/chat/completions", exchange ->
                respond(exchange, 401, "{\"error\":{\"message\":\"invalid api key\"}}"));
        stub.createContext("/invalid/chat/completions", exchange ->
                respond(exchange, 200, chatCompletion("{\"result\":{}}")));
        stub.createContext("/slow/chat/completions", exchange -> {
            try {
                Thread.sleep(2500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, chatCompletion("{\"ok\":true}"));
        });
        stub.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        stub.start();
    }

    @AfterAll
    static void stopStub() {
        if (stub != null) {
            stub.stop(0);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.auth.cookies.secure", () -> "false");
        // 测试桩在 127.0.0.1，必须放行 http 并关闭 SSRF 主机拦截；读取超时压到 1s 触发 AI_TIMEOUT。
        registry.add("app.ai.allow-insecure-base-url", () -> "true");
        registry.add("app.ai.ssrf-guard-enabled", () -> "false");
        registry.add("app.ai.connect-timeout", () -> "1s");
        registry.add("app.ai.read-timeout", () -> "1s");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private CompanyMapper companyMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String token;
    private long ownerId;

    @BeforeEach
    void seedOwner() throws Exception {
        String email = "ai-" + OWNER_SEQ.incrementAndGet() + "@example.invalid";
        OwnerAccount account = new OwnerAccount();
        account.setId(IdWorker.getId());
        account.setOwnerId(account.getId());
        account.setEmail(email);
        account.setNormalizedEmail(email);
        account.setDisplayName("ai-owner");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        ownerId = account.getOwnerId();

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF))
                        .header("X-CSRF-Token", CSRF)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn();
        token = json(login).path("data").path("accessToken").asText();
    }

    // ------------------------------------------------------------------ 未配置

    @Test
    void unconfiguredProviderIsRejectedAndLeavesNoRun() throws Exception {
        long companyId = createCompany("Unconfigured GmbH", true, "PCB Buyer", "51-200");

        MvcResult result = analyze(companyId, "req-ai-unconfigured", false);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JsonNode body = json(result);
        assertThat(body.path("details").path("errorKey").asText()).isEqualTo("AI_NOT_CONFIGURED");
        assertThat(body.path("details").path("capability").asText()).isEqualTo("provider");
        assertThat(count("ai_runs", ownerId)).isZero();
        assertThat(count("ai_analyses", ownerId)).isZero();
    }

    // ------------------------------------------------------------------ 仿真往返 + 人工应用

    @Test
    void demoRoundTripRecordsRunAppliesGradeAndWritesAudit() throws Exception {
        long companyId = createCompany("Demo Circuits GmbH", true, "PCB Buyer", "51-200");
        seedContact(companyId, "Nina Procure", "Procurement Manager", "VALID");
        seedContact(companyId, "Tom Buyer", "Buyer", "UNVERIFIED");
        seedTrade(companyId, "853400", "Printed circuits, multilayer", LocalDate.now().minusDays(30));
        seedTrade(companyId, "853400", "Printed circuits, rigid", LocalDate.now().minusDays(120));
        seedTrade(companyId, "847330", "Computer parts", LocalDate.now().minusDays(20));

        saveAi(1L, demoBody(5));
        MvcResult analyzed = analyze(companyId, "req-ai-demo", false);
        assertThat(analyzed.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(analyzed).path("data");
        assertThat(data.path("id").asText()).startsWith("AI-");
        assertThat(data.path("result").path("evidence").size()).isGreaterThan(0);
        assertThat(data.path("result").path("purchasingEvidence").size()).isEqualTo(2);
        assertThat(data.path("score").path("knownWeight").asInt()).isGreaterThan(0);
        assertThat(data.path("score").path("total").asInt()).isGreaterThan(0);
        assertThat(data.path("suggestedGrade").asText()).isIn("A", "B", "C", "D");
        assertThat(data.path("inputs").path("run").asText()).startsWith("RUN-");
        assertThat(data.path("confidence").asText()).isIn("High", "Medium", "Low");

        // 台账：请求 ID、外发字段、状态、耗时齐全。
        Map<String, Object> run = jdbcTemplate.queryForMap(
                "SELECT status, request_id, shared_fields::text AS fields, duration_ms, error_key"
                        + " FROM ai_runs WHERE owner_id = ? ORDER BY started_at DESC LIMIT 1", ownerId);
        assertThat(run.get("status")).isEqualTo("COMPLETED");
        assertThat(run.get("request_id")).isEqualTo("req-ai-demo");
        assertThat(String.valueOf(run.get("fields"))).contains("tradeRecords");
        assertThat(run.get("error_key")).isNull();

        // 只写派生分数，等级仍是原值（人工确认前不能改等级）。
        Map<String, Object> company = jdbcTemplate.queryForMap(
                "SELECT lead_score, lead_grade FROM companies WHERE id = ?", companyId);
        assertThat(((Number) company.get("lead_score")).intValue()).isPositive();
        assertThat(company.get("lead_grade")).isNull();

        JsonNode history = json(mockMvc.perform(get("/api/v1/ai/companies/" + companyId + "/history")
                .header("Authorization", "Bearer " + token)).andReturn()).path("data");
        assertThat(history.path("total").asLong()).isEqualTo(1);
        String analysisId = history.path("records").get(0).path("id").asText();
        assertThat(json(mockMvc.perform(get("/api/v1/ai/analysis/" + analysisId)
                .header("Authorization", "Bearer " + token)).andReturn())
                .path("data").path("id").asText()).isEqualTo(analysisId);

        // 未确认 → 422，不写公司；确认 → 200 且写审计。
        MvcResult unconfirmed = applyGrade(companyId, analysisId, false);
        assertThat(unconfirmed.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(unconfirmed).path("details").path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("confirmed");

        MvcResult applied = applyGrade(companyId, analysisId, true);
        assertThat(applied.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(applied).path("data").path("changed").asBoolean()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT lead_grade FROM companies WHERE id = ?", String.class, companyId))
                .isEqualTo(data.path("suggestedGrade").asText());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE owner_id = ? AND action = 'ai.grade-applied'",
                Integer.class, ownerId)).isEqualTo(1);

        // 台账分页暴露失败/成功状态与请求 ID；今日用量递增。
        JsonNode runs = json(mockMvc.perform(get("/api/v1/ai/runs")
                .header("Authorization", "Bearer " + token)).andReturn()).path("data");
        assertThat(runs.path("total").asLong()).isEqualTo(1);
        assertThat(runs.path("records").get(0).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(runs.path("records").get(0).path("requestId").asText()).isEqualTo("req-ai-demo");
        assertThat(runs.path("settings").path("runsToday").asLong()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 外部失败三态

    @Test
    void authFailureTimeoutAndInvalidOutputAreDistinct() throws Exception {
        long companyId = createCompany("Stub Buyer GmbH", true, "PCB Buyer", "11-50");
        int port = stub.getAddress().getPort();

        saveAi(1L, externalBody("http://127.0.0.1:" + port + "/auth"));
        MvcResult auth = analyze(companyId, "req-ai-auth", false);
        assertThat(auth.getResponse().getStatus()).isEqualTo(502);
        assertThat(json(auth).path("details").path("errorKey").asText()).isEqualTo("AI_AUTH_FAILED");
        assertThat(json(auth).path("details").path("upstreamStatus").asInt()).isEqualTo(401);

        saveAi(2L, externalBody("http://127.0.0.1:" + port + "/slow"));
        long started = System.nanoTime();
        MvcResult timeout = analyze(companyId, "req-ai-timeout", false);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(timeout.getResponse().getStatus()).isEqualTo(504);
        assertThat(json(timeout).path("details").path("errorKey").asText()).isEqualTo("AI_TIMEOUT");
        assertThat(json(timeout).path("details").path("timeoutMs").asLong()).isEqualTo(1000L);
        assertThat(elapsedMs).isLessThan(2400L);

        saveAi(3L, externalBody("http://127.0.0.1:" + port + "/invalid"));
        MvcResult invalid = analyze(companyId, "req-ai-invalid", false);
        assertThat(invalid.getResponse().getStatus()).isEqualTo(502);
        assertThat(json(invalid).path("details").path("errorKey").asText()).isEqualTo("AI_UPSTREAM_ERROR");
        assertThat(json(invalid).path("details").path("reason").asText()).isEqualTo("INVALID_OUTPUT");

        // 三次失败都留在台账里，错误键不同，请求 ID 可回溯。
        List<Map<String, Object>> runs = jdbcTemplate.queryForList(
                "SELECT status, error_key, request_id FROM ai_runs WHERE owner_id = ?"
                        + " ORDER BY started_at ASC", ownerId);
        assertThat(runs).hasSize(3);
        assertThat(runs).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("FAILED"));
        assertThat(runs).extracting(row -> row.get("error_key"))
                .containsExactly("AI_AUTH_FAILED", "AI_TIMEOUT", "AI_UPSTREAM_ERROR");
        assertThat(runs).extracting(row -> row.get("request_id"))
                .containsExactly("req-ai-auth", "req-ai-timeout", "req-ai-invalid");
        assertThat(count("ai_analyses", ownerId)).isZero();
    }

    // ------------------------------------------------------------------ 草稿与回复

    @Test
    void emailDraftAndReplyAnalysisStayWithinAllowlist() throws Exception {
        long companyId = createCompany("Draft Circuits GmbH", true, "PCB Buyer", "51-200");
        long contactId = seedContact(companyId, "Ava Manager", "Procurement Manager", "VALID");
        seedTrade(companyId, "853400", "Printed circuits, multilayer", LocalDate.now().minusDays(40));
        saveAi(1L, demoBody(10));

        MvcResult draft = mockMvc.perform(post("/api/v1/ai/emails/generate")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Request-Id", "req-ai-draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":" + companyId + ",\"contactId\":\"" + contactId + "\","
                                + "\"product\":\"HDI PCB\",\"emailType\":\"First Outreach\","
                                + "\"tone\":\"Professional\",\"background\":\"Met at HK fair\"}"))
                .andReturn();
        assertThat(draft.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(draft).path("data");
        assertThat(data.path("id").asText()).startsWith("GEN-");
        assertThat(data.path("subject").asText()).isNotBlank();
        assertThat(data.path("body").asText()).contains("HDI PCB");
        assertThat(data.path("chineseExplanation").asText()).isNotBlank();
        assertThat(data.path("personalizationEvidence").size()).isGreaterThan(0);
        assertThat(data.path("warnings").size()).isGreaterThan(0);
        // 外发字段只有姓名/职务，绝不含联系人邮箱。
        String shared = jdbcTemplate.queryForObject(
                "SELECT shared_fields::text FROM ai_runs WHERE owner_id = ? AND type = 'EMAIL_GENERATION'",
                String.class, ownerId);
        assertThat(shared).contains("contactName", "jobTitle").doesNotContain("@");

        JsonNode drafts = json(mockMvc.perform(get("/api/v1/ai/emails/drafts?companyId=" + companyId)
                .header("Authorization", "Bearer " + token)).andReturn()).path("data");
        assertThat(drafts.path("total").asLong()).isEqualTo(1);

        MvcResult tooShort = mockMvc.perform(post("/api/v1/ai/emails/analyze")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"ok\"}"))
                .andReturn();
        assertThat(tooShort.getResponse().getStatus()).isEqualTo(422);

        MvcResult reply = mockMvc.perform(post("/api/v1/ai/emails/analyze")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Request-Id", "req-ai-reply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Please remove me from your list immediately.\"}"))
                .andReturn();
        assertThat(reply.getResponse().getStatus()).isEqualTo(200);
        JsonNode analysis = json(reply).path("data");
        assertThat(analysis.path("intent").asText()).isEqualTo("Unsubscribe request");
        assertThat(analysis.path("unsubscribeIntent").asText()).isEqualTo("Explicit");
        assertThat(analysis.path("evidence").size()).isGreaterThan(0);
        assertThat(analysis.path("run").asText()).startsWith("RUN-");

        JsonNode meta = json(mockMvc.perform(get("/api/v1/ai/meta")
                .header("Authorization", "Bearer " + token)).andReturn()).path("data");
        assertThat(meta.path("settings").path("provider").asText()).isEqualTo("DEMO_FIXTURE");
        assertThat(meta.path("settings").path("runsToday").asLong()).isEqualTo(2);
        assertThat(draft.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain(API_KEY);
    }

    // ------------------------------------------------------------------ 跨 Owner

    @Test
    void analysisOfAnotherOwnerIsNotFound() throws Exception {
        long companyId = createCompany("Owner A GmbH", true, "PCB Buyer", "51-200");
        saveAi(1L, demoBody(5));
        JsonNode analysis = json(analyze(companyId, "req-ai-owner", false)).path("data");
        String analysisId = analysis.path("id").asText();
        assertThat(analysisId).startsWith("AI-");

        String otherToken = seedOtherOwnerToken();
        MvcResult other = mockMvc.perform(get("/api/v1/ai/analysis/" + analysisId)
                .header("Authorization", "Bearer " + otherToken)).andReturn();
        assertThat(other.getResponse().getStatus()).isEqualTo(404);
        assertThat(json(other).path("details").path("errorKey").asText()).isEqualTo("NOT_FOUND");
    }

    // ------------------------------------------------------------------ 额度

    @Test
    void dailyQuotaCountsAttemptsAndRejectsWithScope() throws Exception {
        long companyId = createCompany("Quota Buyer GmbH", true, "PCB Buyer", "51-200");
        saveAi(1L, demoBody(1));

        assertThat(analyze(companyId, "req-ai-quota-1", true).getResponse().getStatus()).isEqualTo(200);
        MvcResult rejected = analyze(companyId, "req-ai-quota-2", true);

        assertThat(rejected.getResponse().getStatus()).isEqualTo(429);
        JsonNode details = json(rejected).path("details");
        assertThat(details.path("errorKey").asText()).isEqualTo("RATE_LIMITED");
        assertThat(details.path("scope").asText()).isEqualTo("AI_DAILY_RUNS");
        assertThat(details.path("limit").asInt()).isEqualTo(1);
        assertThat(details.path("used").asInt()).isEqualTo(1);
        assertThat(rejected.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(count("ai_runs", ownerId)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ helpers

    private MvcResult analyze(long companyId, String requestId, boolean score) throws Exception {
        return mockMvc.perform(post("/api/v1/ai/companies/" + companyId + (score ? "/score" : "/analyze"))
                        .header("Authorization", "Bearer " + token)
                        .header("X-Request-Id", requestId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Importer of consumer electronics\","
                                + "\"products\":\"PCB, PCBA\",\"includeTrades\":true}"))
                .andReturn();
    }

    private MvcResult applyGrade(long companyId, String analysisId, boolean confirmed) throws Exception {
        return mockMvc.perform(post("/api/v1/ai/companies/" + companyId + "/apply-grade")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisId\":\"" + analysisId + "\",\"confirmed\":" + confirmed + "}"))
                .andReturn();
    }

    private void saveAi(long version, String body) throws Exception {
        MvcResult result = mockMvc.perform(put("/api/v1/settings/ai")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{" + body + ",\"version\":" + version + "}"))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    private static String demoBody(int maxDailyRuns) {
        return "\"provider\":\"DEMO_FIXTURE\",\"temperature\":0.2,\"maxTokens\":512,"
                + "\"model\":\"demo-fixture (rule-based)\",\"maxDailyRuns\":" + maxDailyRuns;
    }

    private static String externalBody(String baseUrl) {
        return "\"provider\":\"OPENAI_COMPATIBLE\",\"baseUrl\":\"" + baseUrl + "\","
                + "\"model\":\"gpt-test\",\"temperature\":0.2,\"maxTokens\":256,"
                + "\"maxDailyRuns\":10,\"apiKey\":\"" + API_KEY + "\"";
    }

    private long createCompany(String name, boolean pcbRelated, String type, String size) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(ownerId);
        company.setCompanyName(name);
        company.setDomain(name.toLowerCase().replaceAll("[^a-z0-9]+", "") + ".example");
        company.setWebsite("https://" + company.getDomain());
        company.setCountryName("Germany");
        company.setCountryCode("DE");
        company.setCompanyType(type);
        company.setIndustry("Electronics");
        company.setEmployeeSize(size);
        company.setProducts("PCB, PCBA");
        company.setDescription("Importer of consumer electronics");
        company.setPcbRelated(pcbRelated);
        company.setLeadScore(0);
        company.setLeadGrade(null);
        company.setLeadStatus("NEW");
        company.setSource("CUSTOMS");
        company.setState("active");
        company.setVersion(0L);
        company.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        company.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        companyMapper.insert(company);
        return company.getId();
    }

    private long seedContact(long companyId, String name, String title, String emailStatus) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO contacts (id, owner_id, company_id, full_name, job_title,"
                        + " email, email_status, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 0, now(), now())",
                id, ownerId, companyId, name, title,
                name.toLowerCase().replaceAll("[^a-z]+", ".") + "@" + companyId + ".example", emailStatus);
        return id;
    }

    /** 另建一个 Owner 会话，用于证明跨 Owner 读取一律 404。 */
    private String seedOtherOwnerToken() throws Exception {
        String email = "ai-other-" + OWNER_SEQ.incrementAndGet() + "@example.invalid";
        OwnerAccount account = new OwnerAccount();
        account.setId(IdWorker.getId());
        account.setOwnerId(account.getId());
        account.setEmail(email);
        account.setNormalizedEmail(email);
        account.setDisplayName("other");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF))
                        .header("X-CSRF-Token", CSRF)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn();
        return json(login).path("data").path("accessToken").asText();
    }

    private void seedTrade(long companyId, String hsCode, String description, LocalDate date) {
        jdbcTemplate.update("INSERT INTO trade_records (id, owner_id, importer, exporter, hs_code,"
                        + " description, pcb_relevance, shipment_date, quantity, quantity_unit, value,"
                        + " currency, provider, company_id, linked_by, linked_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 100, 'PCS', 1000, 'USD', 'TEST_CSV', ?,"
                        + " 'MANUAL', now())",
                IdWorker.getId(), ownerId, "Demo Importer", "Demo Exporter", hsCode, description,
                "853400".equals(hsCode) ? "PCB_HS" : "NOT_PCB", date, companyId);
    }

    private long count(String table, long owner) {
        Long value = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE owner_id = ?", Long.class, owner);
        return value == null ? 0 : value;
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String chatCompletion(String content) {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
                + quote(content) + "}}]}";
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
