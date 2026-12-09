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
 * J11 搜索幂等与采集任务重试/取消（API-07.02、API-07.03、API-07.04 的 HTTP 面）。
 *
 * <p>覆盖：同一幂等键重放不产生第二条搜索；不同键产生新搜索；搜索历史可读；
 * 采集任务重试重置 attempt 并写日志；取消先置 cancelRequested（契约口径）。
 * 采集执行本身（写 raw_data）在 CrawlExecutorHttpTest 用真实执行器验证。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchCrawlHttpTest {

    private static final String DB_NAME = "pcb_j11_search";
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
    void seedOwner() throws Exception {
        long ownerId = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits());
        try (Connection connection = DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (id, owner_id, email, normalized_email, display_name, "
                    + "password_hash, role, state, created_at) VALUES ("
                    + ownerId + ", " + ownerId + ", 'search-owner@example.com', 'search-owner@example.com', "
                    + "'Search Owner', '" + passwordEncoder.encode("Search123!") + "', 'OWNER', 'active', now())");
        }
    }

    @BeforeEach
    void login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"search-owner@example.com\",\"password\":\"Search123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        token = json(result).get("data").get("accessToken").asText();
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.execute("TRUNCATE TABLE crawl_task_logs, raw_data, crawl_tasks, searches, lead_sources, import_batches RESTART IDENTITY CASCADE");
    }

    @Test
    void sameIdempotencyKeyReplaysSearchWithoutCreatingSecondOne() throws Exception {
        createEnabledSource();

        MvcResult first = postSearch("pcb manufacturer", "idem-search-1");
        assertThat(first.getResponse().getStatus()).isEqualTo(202);
        JsonNode firstBody = json(first);
        // SearchWithTasks 形状：{search, tasks, replayed}，replayed 在 data 层、taskIds 在 search 层。
        JsonNode search = firstBody.get("data").get("search");
        assertThat(search.get("id").asLong()).isPositive();
        // 一个已启用来源 → 一条采集子任务（契约 §4）。
        assertThat(search.get("taskIds")).hasSize(1);
        assertThat(firstBody.get("data").get("replayed").asBoolean()).isFalse();

        MvcResult second = postSearch("pcb manufacturer", "idem-search-1");
        assertThat(second.getResponse().getStatus()).isEqualTo(202);
        JsonNode secondBody = json(second);
        assertThat(secondBody.get("data").get("replayed").asBoolean()).isTrue();
        assertThat(secondBody.get("data").get("search").get("id").asLong()).isEqualTo(search.get("id").asLong());

        // 库里只有一条搜索：重放没有产生第二条。
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM searches WHERE owner_id = (SELECT id FROM users WHERE email='search-owner@example.com')",
                Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void differentIdempotencyKeysCreateDistinctSearchesListedInHistory() throws Exception {
        createEnabledSource();

        postSearch("pcb manufacturer", "idem-search-a");
        postSearch("pcb manufacturer", "idem-search-b");

        MvcResult history = mockMvc.perform(get("/api/v1/search-history")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode records = json(history).get("data");
        assertThat(records).hasSize(2);
        assertThat(records.get(0).get("keyword").asText()).isEqualTo("pcb manufacturer");
        // 无结果时 resultCount 为 0：零结果是正常结果，不是失败。
        assertThat(records.get(0).get("resultCount").asInt()).isEqualTo(0);
    }

    @Test
    void retryResetsAttemptAndWritesLog() throws Exception {
        long taskId = seedCrawlTask("FAILED");

        MvcResult result = mockMvc.perform(post("/api/v1/crawl-tasks/" + taskId + "/retry")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode data = json(result).get("data");
        // 重试把终态任务回 PENDING（attempt 归零、due=now），命令事件同事务重发。
        assertThat(data.get("status").asText()).isEqualTo("PENDING");
        assertThat(data.get("attempt").asInt()).isEqualTo(0);

        Integer logs = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crawl_task_logs WHERE task_id = " + taskId, Integer.class);
        assertThat(logs).isGreaterThanOrEqualTo(1);
    }

    @Test
    void cancelSetsCancelRequestedPerContract() throws Exception {
        long taskId = seedCrawlTask("PENDING");

        MvcResult result = mockMvc.perform(post("/api/v1/crawl-tasks/" + taskId + "/cancel")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        // 契约口径：取消先置 cancelRequested（视图 cancelRequested=true），状态保持 PENDING；
        // Worker 检查点确认后才落 CANCELLED——API 面此刻不应出现 CANCELLED。
        assertThat(json(result).get("data").get("status").asText()).isEqualTo("PENDING");
        assertThat(json(result).get("data").get("cancelRequested").asBoolean()).isTrue();

        Integer cancelled = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crawl_tasks WHERE id = " + taskId + " AND status = 'CANCELLED'",
                Integer.class);
        assertThat(cancelled).isEqualTo(0);
        Integer marked = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crawl_tasks WHERE id = " + taskId
                        + " AND cancel_requested_at IS NOT NULL",
                Integer.class);
        assertThat(marked).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private MvcResult postSearch(String keyword, String idempotencyKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("keyword", keyword);
        body.put("country", "CN");
        body.put("sources", java.util.List.of("WEBSITE"));
        body.put("idempotencyKey", idempotencyKey);
        return mockMvc.perform(post("/api/v1/search")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andReturn();
    }

    private void createEnabledSource() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Website Search");
        body.put("type", "WEBSITE");
        mockMvc.perform(post("/api/v1/sources")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
    }

    /** 直接种一条指定状态的采集任务（执行器本身由 CrawlExecutorHttpTest 验证）。 */
    private long seedCrawlTask(String status) {
        jdbcTemplate.update("INSERT INTO searches (id, owner_id, keyword, status, result_limit, idempotency_key) "
                + "VALUES (999001, (SELECT id FROM users WHERE email='search-owner@example.com'), 'seed', 'RUNNING', 25, 'seed-key')");
        jdbcTemplate.update("INSERT INTO crawl_tasks (id, owner_id, search_id, task_name, source_type, status, attempt, max_attempts, due_at) "
                + "VALUES (999101, (SELECT id FROM users WHERE email='search-owner@example.com'), 999001, 'seed task', 'WEBSITE', '"
                + status + "', 1, 3, now())");
        return 999101L;
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
