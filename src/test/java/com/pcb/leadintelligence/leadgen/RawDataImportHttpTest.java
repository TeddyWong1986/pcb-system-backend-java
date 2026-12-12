package com.pcb.leadintelligence.leadgen;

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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J11 原始记录五态幂等导入（API-07.04 导入面 + API-CONTRACT §3 幂等五态）。
 *
 * <p>五态断言：全新 RAW → IMPORTED(outcome=CREATED)；域名已存在 → LINKED_EXISTING
 * （不新建公司，details.companyId 指向占用者）；IN_REVIEW → ALREADY_IN_REVIEW；
 * 重复导入同一记录 → ALREADY_IMPORTED；批次 imported 计数随导入累计。
 * 采集侧「不直接写 CRM」由 CrawlExecutorHttpTest 反证（采集完成无公司行）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RawDataImportHttpTest {

    private static final String DB_NAME = "pcb_j11_import";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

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
    void seed() throws Exception {
        long ownerId = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits());
        try (Connection connection = DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (id, owner_id, email, normalized_email, display_name, "
                    + "password_hash, role, state, created_at) VALUES ("
                    + ownerId + ", " + ownerId + ", 'import-owner@example.com', 'import-owner@example.com', "
                    + "'Import Owner', '" + passwordEncoder.encode("Import123!") + "', 'OWNER', 'active', now())");
            statement.executeUpdate("INSERT INTO searches (id, owner_id, keyword, status, result_limit, idempotency_key) "
                    + "VALUES (777001, " + ownerId + ", 'import seed', 'COMPLETED', 25, 'import-seed-key')");
            statement.executeUpdate("INSERT INTO crawl_tasks (id, owner_id, search_id, task_name, source_type, status, attempt, max_attempts, due_at) "
                    + "VALUES (777101, " + ownerId + ", 777001, 'import seed task', 'WEBSITE', 'COMPLETED', 1, 3, now())");
        }
    }

    @BeforeEach
    void login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"import-owner@example.com\",\"password\":\"Import123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        token = json(result).get("data").get("accessToken").asText();
    }

    @BeforeEach
    void seedRawRecords() {
        // 每个用例前清空可变表：公司（导入会新建）与原始记录（用例间互不污染）。
        jdbcTemplate.execute("TRUNCATE TABLE companies, raw_data, import_batches RESTART IDENTITY CASCADE");
        // 域名占用者：导入同域名记录时应 LINKED_EXISTING 而不是新建公司。
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, domain, website, industry) "
                + "VALUES (777201, (SELECT id FROM users WHERE email='import-owner@example.com'), "
                + "'Existing Domain Co', 'taken.example.com', 'https://taken.example.com', 'PCB Manufacturing')");
        // 三条 RAW/IN_REVIEW 原始记录（采集器产物形态：payload 为供应商原文）。
        jdbcTemplate.update("INSERT INTO raw_data (id, owner_id, task_id, search_id, provider, source_type, "
                + "provider_record_id, keyword, country_code, license_basis, idempotency_key, processing_status, payload) "
                + "VALUES (777301, (SELECT id FROM users WHERE email='import-owner@example.com'), 777101, 777001, 'mock', 'WEBSITE', "
                + "'rec-new', 'pcb', 'CN', 'SIMULATED_PROVIDER', 'raw-new', 'RAW', "
                + "jsonb_build_object('companyName','Brand New Co','website','https://brand-new.example.com','email','a@brand-new.example.com'))");
        jdbcTemplate.update("INSERT INTO raw_data (id, owner_id, task_id, search_id, provider, source_type, "
                + "provider_record_id, keyword, country_code, license_basis, idempotency_key, processing_status, payload) "
                + "VALUES (777302, (SELECT id FROM users WHERE email='import-owner@example.com'), 777101, 777001, 'mock', 'WEBSITE', "
                + "'rec-taken', 'pcb', 'CN', 'SIMULATED_PROVIDER', 'raw-taken', 'RAW', "
                + "jsonb_build_object('companyName','Taken Domain Co','website','https://taken.example.com','email','b@taken.example.com'))");
        jdbcTemplate.update("INSERT INTO raw_data (id, owner_id, task_id, search_id, provider, source_type, "
                + "provider_record_id, keyword, country_code, license_basis, idempotency_key, processing_status, payload) "
                + "VALUES (777303, (SELECT id FROM users WHERE email='import-owner@example.com'), 777101, 777001, 'mock', 'WEBSITE', "
                + "'rec-review', 'pcb', 'CN', 'SIMULATED_PROVIDER', 'raw-review', 'IN_REVIEW', "
                + "jsonb_build_object('companyName','Review Pending Co','website','https://review.example.com','email','c@review.example.com'))");
    }

    @Test
    void freshRawImportsAsCreated() throws Exception {
        MvcResult result = importRecord(777301L, null);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(result).get("data");
        assertThat(data.get("outcome").asText()).isEqualTo("CREATED");
        assertThat(data.get("companyId").asLong()).isPositive();
        // 公司确实落库：采集进程不直接写 CRM，导入动作才推进 companies。
        assertThat(companyCountByName("Brand New Co")).isEqualTo(1);
    }

    @Test
    void existingDomainLinksInsteadOfCreating() throws Exception {
        MvcResult result = importRecord(777302L, null);
        JsonNode data = json(result).get("data");
        assertThat(data.get("outcome").asText()).isEqualTo("LINKED_EXISTING");
        assertThat(data.get("companyId").asLong()).isEqualTo(777201L);
        assertThat(companyCountByName("Taken Domain Co")).isEqualTo(0);
    }

    @Test
    void reviewPendingRecordIsReportedAlreadyInReview() throws Exception {
        MvcResult result = importRecord(777303L, null);
        JsonNode data = json(result).get("data");
        assertThat(data.get("outcome").asText()).isEqualTo("ALREADY_IN_REVIEW");
        // companyId 为 null 时被 non_null 省略：字段缺席即「未关联公司」。
        assertThat(data.has("companyId")).isFalse();
    }

    @Test
    void repeatedImportIsIdempotent() throws Exception {
        importRecord(777301L, null);
        MvcResult second = importRecord(777301L, null);
        JsonNode data = json(second).get("data");
        assertThat(data.get("outcome").asText()).isEqualTo("ALREADY_IMPORTED");
        // 幂等五态：重复导入不产生第二条公司。
        assertThat(companyCountByName("Brand New Co")).isEqualTo(1);
    }

    @Test
    void batchImportedCountAccumulates() throws Exception {
        long batchId = createBatch(3);

        importRecord(777301L, batchId);
        importRecord(777302L, batchId);
        importRecord(777303L, batchId);

        MvcResult batch = mockMvc.perform(get("/api/v1/imports/" + batchId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(batch).get("data");
        assertThat(data.get("total").asInt()).isEqualTo(3);
        // imported 只计真正推进 CRM 的（CREATED + LINKED_EXISTING），人工复核不算。
        assertThat(data.get("imported").asInt()).isEqualTo(2);
        // API-08.04：搜索入口也写逐行结果，批次页能看到 created/linked 而不是只有 imported。
        assertThat(data.get("created").asInt()).isEqualTo(1);
        assertThat(data.get("linked").asInt()).isEqualTo(1);

        MvcResult rows = mockMvc.perform(get("/api/v1/imports/" + batchId + "/rows")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rowData = json(rows).get("data");
        assertThat(rowData).hasSize(2);
        assertThat(rowData.get(0).get("outcome").asText()).isEqualTo("CREATED");
        assertThat(rowData.get(1).get("outcome").asText()).isEqualTo("LINKED");
    }

    @Test
    void rawDataListIsOwnerScopedAndPaginated() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/raw-data?page=1&size=2")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode records = json(result).get("data");
        assertThat(records).hasSize(2);
        assertThat(records.get(0).get("id").asLong()).isGreaterThan(records.get(1).get("id").asLong());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private MvcResult importRecord(long rawId, Long batchId) throws Exception {
        String path = "/api/v1/raw-data/" + rawId + "/import" + (batchId == null ? "" : "?batchId=" + batchId);
        return mockMvc.perform(post(path).header("Authorization", "Bearer " + token)).andReturn();
    }

    private long createBatch(int total) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "RAW");
        body.put("label", "J11 batch");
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

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
