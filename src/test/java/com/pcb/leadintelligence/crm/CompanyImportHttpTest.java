package com.pcb.leadintelligence.crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API-08.04：两套导入入口的契约回归（搜索/采集结果入口 + 数据中心 CSV 入口）。
 *
 * <p>断言：
 * <ul>
 *   <li>{@code POST /imports} 的类型受控：{@code SEARCH_RESULTS} 这类旧值返回 422，
 *       不再让数据库 CHECK 抛成 500；{@code RAW} 正常受理；</li>
 *   <li>{@code POST /companies/import-preview} 逐行判定 create/link/review/invalid 且不写库；</li>
 *   <li>{@code POST /companies/batch-import} 落 import_batches 账本，明细可从
 *       {@code GET /imports/{batchId}/rows} 查回，汇总计数与行级结果一致；</li>
 *   <li>幂等键同键同体返回首次批次（replayed=true），不重复建公司。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyImportHttpTest {

    private static final String DB_NAME = "pcb_api0804_import";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String OWNER_EMAIL = "api0804-owner@example.com";
    private static final String OWNER_PASSWORD = "Import0804!";

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.clean-disabled", () -> "true");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String token;

    @BeforeAll
    void seedOwner() throws Exception {
        long ownerId = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits());
        try (Connection connection = DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (id, owner_id, email, normalized_email, display_name, "
                    + "password_hash, role, state, created_at) VALUES ("
                    + ownerId + ", " + ownerId + ", '" + OWNER_EMAIL + "', '" + OWNER_EMAIL + "', "
                    + "'API0804 Owner', '" + passwordEncoder.encode(OWNER_PASSWORD) + "', 'OWNER', 'active', now())");
        }
    }

    @BeforeEach
    void login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + OWNER_EMAIL + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        token = json(result).get("data").get("accessToken").asText();
    }

    @BeforeEach
    void resetData() {
        jdbcTemplate.execute("TRUNCATE TABLE companies, import_batches, import_batch_rows, "
                + "duplicate_review_cases, duplicate_decisions, company_sources, audit_events "
                + "RESTART IDENTITY CASCADE");
        // 域名占用者：CSV 行同域名应 link 而不是新建。
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, normalized_name, domain, website, industry) "
                + "VALUES (880201, (SELECT id FROM users WHERE email='" + OWNER_EMAIL + "'), "
                + "'Taken Domain Co', 'taken domain co', 'taken.example.com', 'https://taken.example.com', 'PCB Manufacturing')");
        // 名称占用者（无域名）：CSV 行同归一化名称应进人工复核。
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, normalized_name, country_code, industry) "
                + "VALUES (880202, (SELECT id FROM users WHERE email='" + OWNER_EMAIL + "'), "
                + "'Existing Name Co', 'existing name co', 'DE', 'PCB Manufacturing')");
    }

    // ------------------------------------------------------------------ 入口 A：搜索/采集结果

    @Test
    void unknownBatchTypeIsRejectedWithValidationErrorNot500() throws Exception {
        mockMvc.perform(post("/api/v1/imports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SEARCH_RESULTS\",\"label\":\"search run\",\"total\":2}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void batchListExposesPerRowOutcomeCounts() throws Exception {
        long batchId = createBatch("RAW", 2);
        mockMvc.perform(get("/api/v1/imports?page=1&size=10")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        MvcResult result = mockMvc.perform(get("/api/v1/imports/" + batchId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(result).get("data");
        assertThat(data.get("type").asText()).isEqualTo("RAW");
        assertThat(data.get("total").asInt()).isEqualTo(2);
        assertThat(data.get("created").asInt()).isZero();
        assertThat(data.get("linked").asInt()).isZero();
        assertThat(data.get("review").asInt()).isZero();
        assertThat(data.get("failed").asInt()).isZero();
    }

    // ------------------------------------------------------------------ 入口 B：数据中心 CSV

    @Test
    void previewClassifiesCreateLinkReviewAndInvalidWithoutWriting() throws Exception {
        int companiesBefore = count("companies");
        MvcResult result = mockMvc.perform(post("/api/v1/companies/import-preview")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(csvPayload("preview-key"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(result).get("data");
        assertThat(data.get("rows").asInt()).isEqualTo(5);
        JsonNode counts = data.get("counts");
        assertThat(counts.get("create").asInt()).isEqualTo(1);
        assertThat(counts.get("link").asInt()).isEqualTo(1);
        assertThat(counts.get("review").asInt()).isEqualTo(1);
        assertThat(counts.get("invalid").asInt()).isEqualTo(2);
        assertThat(data.get("invalid")).hasSize(2);
        assertThat(data.get("invalid").get(0).get("row").asInt()).isEqualTo(5);
        assertThat(data.get("invalid").get(1).get("row").asInt()).isEqualTo(6);
        // 预检只读：公司数与批次一条都没变。
        assertThat(count("companies")).isEqualTo(companiesBefore);
        assertThat(count("import_batches")).isZero();
    }

    @Test
    void batchImportWritesBatchLedgerAndRowResults() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/companies/batch-import")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "api0804-import-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(csvPayload("api0804-import-1"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode data = json(result).get("data");
        long batchId = data.get("id").asLong();
        assertThat(data.get("type").asText()).isEqualTo("CSV");
        assertThat(data.get("total").asInt()).isEqualTo(5);
        assertThat(data.get("created").asInt()).isEqualTo(1);
        assertThat(data.get("linked").asInt()).isEqualTo(1);
        assertThat(data.get("review").asInt()).isEqualTo(1);
        assertThat(data.get("failed").asInt()).isEqualTo(2);
        assertThat(data.get("status").asText()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(data.get("replayed").asBoolean()).isFalse();

        // 结果能从批次页查回：5 行逐行 outcome。
        MvcResult rows = mockMvc.perform(get("/api/v1/imports/" + batchId + "/rows")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rowData = json(rows).get("data");
        assertThat(rowData).hasSize(5);
        assertThat(rowData.get(0).get("outcome").asText()).isEqualTo("CREATED");
        assertThat(rowData.get(1).get("outcome").asText()).isEqualTo("LINKED");
        assertThat(rowData.get(2).get("outcome").asText()).isEqualTo("REVIEW");
        assertThat(rowData.get(3).get("outcome").asText()).isEqualTo("FAILED");
        assertThat(rowData.get(4).get("outcome").asText()).isEqualTo("FAILED");

        // 只有 create 行新建公司；link 行不新建。
        assertThat(companyCountByName("Brand New CSV Co")).isEqualTo(1);
        assertThat(count("duplicate_review_cases")).isEqualTo(1);
        // 批次汇总与行级结果一致。
        JsonNode batch = json(mockMvc.perform(get("/api/v1/imports/" + batchId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).get("data");
        assertThat(batch.get("created").asInt()).isEqualTo(1);
        assertThat(batch.get("linked").asInt()).isEqualTo(1);
        assertThat(batch.get("review").asInt()).isEqualTo(1);
        assertThat(batch.get("failed").asInt()).isEqualTo(2);
        assertThat(batch.get("entity").asText()).isEqualTo("Companies");
        assertThat(batch.get("fileName").asText()).isEqualTo("api0804.csv");
    }

    @Test
    void sameIdempotencyKeyReplaysTheFirstBatch() throws Exception {
        MvcResult first = mockMvc.perform(post("/api/v1/companies/batch-import")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(csvPayload("api0804-replay"))))
                .andExpect(status().isCreated())
                .andReturn();
        long firstId = json(first).get("data").get("id").asLong();

        MvcResult second = mockMvc.perform(post("/api/v1/companies/batch-import")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(csvPayload("api0804-replay"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode data = json(second).get("data");
        assertThat(data.get("id").asLong()).isEqualTo(firstId);
        assertThat(data.get("replayed").asBoolean()).isTrue();
        assertThat(count("import_batches")).isEqualTo(1);
        assertThat(companyCountByName("Brand New CSV Co")).isEqualTo(1);
    }

    @Test
    void previewRequiresSourceAndLicence() throws Exception {
        Map<String, Object> body = csvPayload("api0804-missing");
        body.put("license", "");
        mockMvc.perform(post("/api/v1/companies/import-preview")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isUnprocessableEntity());
    }

    // ------------------------------------------------------------------ 辅助

    /** 5 行夹具：create / link / review / 非法国家码 / 公式注入。 */
    private Map<String, Object> csvPayload(String idempotencyKey) {
        List<Map<String, String>> rows = List.of(
                row("Brand New CSV Co", "https://brand-new-csv.example.com", "DE"),
                row("Taken Domain Co", "https://taken.example.com", "DE"),
                row("Existing Name Co", "", "DE"),
                row("Unknown Country Co", "https://unknown-country.example.com", "Germnay"),
                row("=HYPERLINK(\"http://evil.example\")", "https://formula.example.com", "DE"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileName", "api0804.csv");
        body.put("headers", List.of("company_name", "website", "country_code"));
        body.put("rows", rows);
        body.put("delimiter", ",");
        body.put("source", "Vendor licence");
        body.put("license", "Own records");
        body.put("idempotencyKey", idempotencyKey);
        return body;
    }

    private Map<String, String> row(String name, String website, String countryCode) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("company_name", name);
        row.put("website", website);
        row.put("country_code", countryCode);
        return row;
    }

    private long createBatch(String type, int total) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("label", "API-08.04 batch");
        body.put("total", total);
        MvcResult result = mockMvc.perform(post("/api/v1/imports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result).get("data").get("id").asLong();
    }

    private int companyCountByName(String name) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM companies WHERE company_name = '" + name.replace("'", "''") + "'",
                Integer.class);
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
