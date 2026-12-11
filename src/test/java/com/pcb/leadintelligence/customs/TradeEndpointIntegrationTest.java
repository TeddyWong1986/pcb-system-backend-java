package com.pcb.leadintelligence.customs;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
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

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J20 海关交易记录集成验收（API-09.01～09.04，Q-11/Q-15/Q-27/Q-31/Q-32）。
 *
 * <p>真实 PostgreSQL 16 上验证：
 * <ul>
 *   <li>预检只读、逐行拒绝原因、数量缺单位与非 PCB HS 的警告；</li>
 *   <li>导入同口径落库：未知金额/单位保持 {@code null}，币种原样保留，来源记录去重；</li>
 *   <li>幂等重放同批次、同键异体 409、并发同来源记录只落一行；</li>
 *   <li>列表分页、筛选、排序白名单与 stats 全量口径；</li>
 *   <li>关联/取消关联的证据必填、历史留痕与跨 Owner 404；</li>
 *   <li>公司交易 Tab 按币种分别汇总（不跨币种相加）、父公司不存在 404。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TradeEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j20_trade_" + System.nanoTime();
    private static final String OWNER_EMAIL = "trade-owner@example.invalid";
    private static final String OTHER_EMAIL = "trade-other@example.invalid";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.auth.cookies.secure", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private CompanyMapper companyMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private long ownerId;
    private long otherOwnerId;
    private String token;
    private String otherToken;

    @BeforeAll
    void seedOwners() throws Exception {
        ownerId = seedOwner(OWNER_EMAIL, "Trade Owner");
        otherOwnerId = seedOwner(OTHER_EMAIL, "Other Owner");
        token = login(OWNER_EMAIL);
        otherToken = login(OTHER_EMAIL);
    }

    @BeforeEach
    void cleanTradeTables() {
        jdbcTemplate.update("DELETE FROM import_batch_rows");
        jdbcTemplate.update("DELETE FROM trade_records");
        jdbcTemplate.update("DELETE FROM import_batches");
        jdbcTemplate.update("DELETE FROM idempotency_records");
        jdbcTemplate.update("DELETE FROM audit_events");
        jdbcTemplate.update("DELETE FROM companies");
    }

    // ---------------------------------------------------------------- 预检

    @Test
    void previewValidatesRowsAndWritesNothing() throws Exception {
        long companyId = createCompany(ownerId, "Example Circuits GmbH", "example-circuits.example", false);
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("R-1", "Example Circuits GmbH", "example-circuits.example", "853400",
                "2026-10-15", "5000", "PCS", "12500", "USD"));
        rows.add(row("R-2", "Unlinked Buyer", "unknown.example", "847330",
                "2026-09-01", "1200", "", "", ""));
        rows.add(row("R-3", "No Qty Co", "", "853400", "2026-08-01", "", "", "900", "EUR"));
        rows.add(row("", "Missing Everything", "", "85A", "not-a-date", "", "", "", ""));

        MvcResult result = mockMvc.perform(post("/api/v1/customs/import-preview")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(importBody("customs-preview.csv", rows, "preview-key")))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");

        assertThat(data.path("rows").asInt()).isEqualTo(4);
        assertThat(data.path("valid").asInt()).isEqualTo(3);
        assertThat(data.path("linked").asInt()).isEqualTo(1);
        assertThat(data.path("unlinked").asInt()).isEqualTo(2);
        assertThat(data.path("invalid").size()).isEqualTo(1);
        assertThat(data.path("invalid").get(0).path("row").asInt()).isEqualTo(5);
        assertThat(data.path("warnings").size()).isEqualTo(2);
        assertThat(data.path("sample").size()).isEqualTo(3);
        assertThat(data.path("sample").get(0).path("link").asText()).isEqualTo("#" + companyId);

        // 预检不写库：交易、批次、审计都保持 0。
        assertThat(count("trade_records")).isZero();
        assertThat(count("import_batches")).isZero();
        assertThat(count("audit_events")).isZero();
    }

    // ---------------------------------------------------------------- 导入

    @Test
    void importKeepsUnknownValuesAndWritesBatchLedger() throws Exception {
        createCompany(ownerId, "Example Circuits GmbH", "example-circuits.example", false);
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("R-1", "Example Circuits GmbH", "example-circuits.example", "853400",
                "2026-10-15", "5000", "PCS", "12500", "USD"));
        rows.add(row("R-2", "Unlinked Buyer", "unknown.example", "847330",
                "2026-09-01", "1200", "", "", ""));
        rows.add(row("R-3", "No Qty Co", "", "853400", "2026-08-01", "", "", "900", "EUR"));
        rows.add(row("", "Broken Row", "", "85A", "2026-07-01", "", "", "", ""));

        MvcResult result = mockMvc.perform(post("/api/v1/customs/import")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "import-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(importBody("customs.csv", rows, "import-key-1")))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");

        assertThat(data.path("linked").asInt()).isEqualTo(1);
        assertThat(data.path("unlinked").asInt()).isEqualTo(2);
        assertThat(data.path("failed").asInt()).isEqualTo(1);
        assertThat(data.path("status").asText()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(data.path("replayed").asBoolean()).isFalse();
        String batchId = data.path("id").asText();

        assertThat(count("trade_records")).isEqualTo(3);
        Map<String, Object> unlinked = jdbcTemplate.queryForMap(
                "SELECT quantity, quantity_unit, value, currency, pcb_relevance FROM trade_records"
                        + " WHERE owner_id = ? AND source_record_id = 'R-2'", ownerId);
        assertThat(unlinked.get("quantity_unit")).isNull();
        assertThat(unlinked.get("value")).isNull();
        assertThat(unlinked.get("currency")).isNull();
        assertThat(unlinked.get("pcb_relevance")).isEqualTo("VERIFY");

        Map<String, Object> noQty = jdbcTemplate.queryForMap(
                "SELECT quantity, quantity_unit, value, currency, company_id FROM trade_records"
                        + " WHERE owner_id = ? AND source_record_id = 'R-3'", ownerId);
        assertThat(noQty.get("quantity")).isNull();
        assertThat(noQty.get("company_id")).isNull();
        assertThat(noQty.get("currency")).isEqualTo("EUR");

        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT status, imported, idempotency_key, entity FROM import_batches WHERE id = ?",
                Long.valueOf(batchId));
        assertThat(batch.get("status")).isEqualTo("PARTIAL_SUCCESS");
        assertThat(((Number) batch.get("imported")).intValue()).isEqualTo(3);
        assertThat(batch.get("idempotency_key")).isEqualTo("import-key-1");
        assertThat(batch.get("entity")).isEqualTo("Trade records");
        assertThat(count("import_batch_rows")).isEqualTo(4);
    }

    @Test
    void replayingSameKeyReturnsSameBatchWithoutDuplicates() throws Exception {
        createCompany(ownerId, "Example Circuits GmbH", "example-circuits.example", false);
        String body = importBody("customs.csv", List.of(
                row("R-1", "Example Circuits GmbH", "example-circuits.example", "853400",
                        "2026-10-15", "5000", "PCS", "12500", "USD")), "replay-key");

        JsonNode first = importRequest(body, "replay-key").path("data");
        JsonNode second = importRequest(body, "replay-key").path("data");

        assertThat(second.path("id").asText()).isEqualTo(first.path("id").asText());
        assertThat(second.path("replayed").asBoolean()).isTrue();
        assertThat(second.path("linked").asInt()).isEqualTo(1);
        assertThat(count("trade_records")).isEqualTo(1);
        assertThat(count("import_batches")).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        String first = importBody("customs.csv", List.of(
                row("R-1", "Buyer One", "one.example", "853400", "2026-10-15", "", "", "", "")), "conflict-key");
        importRequest(first, "conflict-key");

        String second = importBody("customs.csv", List.of(
                row("R-2", "Buyer Two", "two.example", "853400", "2026-10-16", "", "", "", "")), "conflict-key");
        mockMvc.perform(post("/api/v1/customs/import")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "conflict-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(second))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details.errorKey").value("IDEMPOTENCY_CONFLICT"));
        assertThat(count("trade_records")).isEqualTo(1);
    }

    @Test
    void duplicateSourceRecordIdIsSkipped() throws Exception {
        String body = importBody("customs.csv", List.of(
                row("SUP-42", "Dup Buyer", "", "853400", "2026-10-15", "", "", "", "")), "dup-key-1");
        importRequest(body, "dup-key-1");

        String again = importBody("customs.csv", List.of(
                row("SUP-42", "Dup Buyer", "", "853400", "2026-10-15", "", "", "", "")), "dup-key-2");
        JsonNode second = importRequest(again, "dup-key-2").path("data");

        assertThat(second.path("status").asText()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(second.path("linked").asInt() + second.path("unlinked").asInt()).isZero();
        assertThat(count("trade_records")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM import_batch_rows WHERE outcome = 'SKIPPED'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void concurrentImportsOfSameSourceRecordKeepOneRow() throws Exception {
        String bodyA = importBody("a.csv", List.of(
                row("CONC-1", "Concurrent Buyer", "", "853400", "2026-10-15", "", "", "", "")), "conc-a");
        String bodyB = importBody("b.csv", List.of(
                row("CONC-1", "Concurrent Buyer", "", "853400", "2026-10-15", "", "", "", "")), "conc-b");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return importStatus(bodyA, "conc-a");
            }));
            futures.add(pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return importStatus(bodyB, "conc-b");
            }));
            start.countDown();
            for (Future<Integer> future : futures) {
                assertThat(future.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("trade_records")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 列表

    @Test
    void listPaginatesFiltersAndKeepsStatsScope() throws Exception {
        long companyId = createCompany(ownerId, "Listed Co", "listed.example", false);
        seedRecords(25, companyId);

        JsonNode page = listRequest("?page=1&size=10");
        assertThat(page.path("total").asLong()).isEqualTo(25);
        assertThat(page.path("records").size()).isEqualTo(10);
        assertThat(page.path("stats").path("total").asLong()).isEqualTo(25);
        assertThat(page.path("stats").path("linked").asLong()).isEqualTo(13);
        assertThat(page.path("stats").path("unlinked").asLong()).isEqualTo(12);
        assertThat(page.path("stats").path("pcbHs").asLong()).isEqualTo(25);
        assertThat(page.path("stats").path("unknownValue").asLong()).isEqualTo(12);
        List<String> currencies = objectMapper.convertValue(page.path("stats").path("currencies"),
                objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        assertThat(currencies).containsExactly("EUR", "USD");

        assertThat(listRequest("?page=1&size=10&link=UNLINKED").path("total").asLong()).isEqualTo(12);
        assertThat(listRequest("?page=1&size=10&relevance=VERIFY").path("total").asLong()).isZero();
        assertThat(listRequest("?page=1&size=10&companyId=" + companyId).path("total").asLong())
                .isEqualTo(13);
        assertThat(listRequest("?page=1&size=10&keyword=Budget").path("total").asLong()).isEqualTo(25);
        assertThat(listRequest("?page=1&size=10&country=DE").path("total").asLong()).isEqualTo(13);

        mockMvc.perform(get("/api/v1/customs/records?page=1&size=100000")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errorKey").value("PAGE_SIZE_EXCEEDED"))
                .andExpect(jsonPath("$.details.maxSize").value(100));

        mockMvc.perform(get("/api/v1/customs/records?sort=bogus")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errorKey").value("UNSUPPORTED_SORT"));
    }

    @Test
    void listIsOwnerScopedAndRequiresAuthentication() throws Exception {
        seedRecords(3, null);
        assertThat(listRequest("?page=1&size=10").path("stats").path("total").asLong()).isEqualTo(3);

        MvcResult other = mockMvc.perform(get("/api/v1/customs/records?page=1&size=10")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode otherData = objectMapper.readTree(other.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(otherData.path("total").asLong()).isZero();
        assertThat(otherData.path("stats").path("total").asLong()).isZero();

        mockMvc.perform(get("/api/v1/customs/records"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    // ---------------------------------------------------------------- 详情与关联

    @Test
    void linkAndUnlinkRecordHistoryAndRejections() throws Exception {
        long companyId = createCompany(ownerId, "History Co", "history.example", false);
        long archivedCompanyId = createCompany(ownerId, "Archived Co", "archived.example", true);
        String recordId = seedOneRecord("HIST-1", "History Buyer");

        JsonNode detail = detailRequest(recordId);
        assertThat(detail.path("companyId").isNull()).isTrue();
        assertThat(detail.path("history").size()).isZero();

        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":" + companyId + ",\"reason\":\"importer domain matches the buyer\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.companyId").value(companyId))
                .andExpect(jsonPath("$.data.companyName").value("History Co"))
                .andExpect(jsonPath("$.data.linkedBy").value("MANUAL"));

        JsonNode linked = detailRequest(recordId);
        assertThat(linked.path("history").size()).isEqualTo(1);
        assertThat(linked.path("history").get(0).path("event").asText())
                .isEqualTo("Linked to #" + companyId);
        assertThat(linked.path("history").get(0).path("reason").asText())
                .isEqualTo("importer domain matches the buyer");

        // 证据必填。
        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":" + companyId + ",\"reason\":\"  \"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errorKey").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fieldErrors[0].field").value("reason"));

        // 未知公司。
        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":999999,\"reason\":\"wrong target\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errorKey").value("VALIDATION_FAILED"));

        // 归档公司不可关联。
        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":" + archivedCompanyId + ",\"reason\":\"archived\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details.errorKey").value("COMPANY_ARCHIVED"));

        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":null,\"reason\":\"wrong impostor, unlink\"}"))
                .andExpect(status().isOk());

        JsonNode unlinked = detailRequest(recordId);
        assertThat(unlinked.path("history").size()).isEqualTo(2);
        assertThat(count("audit_events")).isEqualTo(2);

        // 未关联时再取消 → 409。
        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":null,\"reason\":\"already unlinked\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details.errorKey").value("STATE_CONFLICT"));
    }

    @Test
    void crossOwnerRecordIsNotFound() throws Exception {
        String recordId = seedOneRecord("OWN-1", "Owner Buyer");
        long otherCompany = createCompany(otherOwnerId, "Other Co", "other.example", false);

        mockMvc.perform(post("/api/v1/customs/records/" + recordId + "/link")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":" + otherCompany + ",\"reason\":\"cross owner attempt\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/customs/records/" + recordId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/customs/records/not-a-number")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- 公司 Tab

    @Test
    void companyTabSummarisesByCurrencyWithoutAddingThemUp() throws Exception {
        long companyId = createCompany(ownerId, "Tab Co", "tab.example", false);
        createCompany(ownerId, "Other Tab Co", "other-tab.example", false);
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("T-1", "Tab Co", "tab.example", "853400", "2026-10-15", "5000", "PCS", "12500", "USD"));
        rows.add(row("T-2", "Tab Co", "tab.example", "853400", "2026-11-01", "", "", "500", "EUR"));
        rows.add(row("T-3", "Tab Co", "tab.example", "847330", "2026-09-20", "", "", "", ""));
        rows.add(row("T-4", "Different Co", "other-tab.example", "853400", "2026-10-01", "", "", "999", "USD"));
        importRequest(importBody("tab.csv", rows, "tab-key"), "tab-key");

        MvcResult result = mockMvc.perform(get("/api/v1/companies/" + companyId + "/trade-records?page=1&size=10")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(data.path("total").asLong()).isEqualTo(3);
        assertThat(data.path("summary").path("total").asLong()).isEqualTo(3);
        assertThat(data.path("summary").path("pcbHs").asLong()).isEqualTo(2);
        assertThat(data.path("summary").path("lastPcb").asText()).isEqualTo("2026-11-01");
        assertThat(data.path("summary").path("valueByCurrency").path("USD").decimalValue())
                .isEqualByComparingTo("12500");
        assertThat(data.path("summary").path("valueByCurrency").path("EUR").decimalValue())
                .isEqualByComparingTo("500");
        assertThat(data.path("summary").path("unknownValue").asLong()).isEqualTo(1);

        mockMvc.perform(get("/api/v1/companies/999999/trade-records")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.details.errorKey").value("NOT_FOUND"));

        long otherCompany = createCompany(otherOwnerId, "Hidden Co", "hidden.example", false);
        mockMvc.perform(get("/api/v1/companies/" + otherCompany + "/trade-records")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode importRequest(String body, String key) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/customs/import")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private int importStatus(String body, String key) throws Exception {
        return mockMvc.perform(post("/api/v1/customs/import")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
    }

    private JsonNode listRequest(String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/customs/records" + query)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private JsonNode detailRequest(String recordId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/customs/records/" + recordId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private Map<String, String> row(String recordId, String importer, String domain, String hs,
                                    String date, String quantity, String unit, String value,
                                    String currency) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("record_id", recordId);
        row.put("importer", importer);
        row.put("importer_domain", domain);
        row.put("exporter", "Supplier Ltd");
        row.put("hs_code", hs);
        row.put("product_description", "Printed circuit boards");
        row.put("shipment_date", date);
        row.put("quantity", quantity);
        row.put("quantity_unit", unit);
        row.put("trade_value", value);
        row.put("currency", currency);
        row.put("origin_country", "CN");
        row.put("destination_country", "DE");
        return row;
    }

    private String importBody(String fileName, List<Map<String, String>> rows, String key) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileName", fileName);
        body.put("rows", rows);
        body.put("source", "CSV_IMPORT");
        body.put("license", "Customer-provided customs export (authorised sample)");
        body.put("idempotencyKey", key);
        return objectMapper.writeValueAsString(body);
    }

    private long seedOwner(String email, String displayName) {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(email);
        account.setNormalizedEmail(email);
        account.setDisplayName(displayName);
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        return id;
    }

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("accessToken").asText();
    }

    private long createCompany(long owner, String name, String domain, boolean archived) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(owner);
        company.setCompanyName(name);
        company.setDomain(domain);
        company.setState("active");
        company.setVersion(0L);
        company.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        company.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        if (archived) {
            company.setArchivedAt(OffsetDateTime.now(ZoneOffset.UTC));
            company.setArchivedReason("seed archived");
        }
        companyMapper.insert(company);
        return company.getId();
    }

    /** 直接用 SQL 播种交易行（列表分页/统计用，避免走导入放大用例耦合）。 */
    private void seedRecords(int total, Long companyId) {
        for (int i = 0; i < total; i++) {
            boolean linked = companyId != null && i % 2 == 0;
            boolean hasValue = i % 2 == 0;
            jdbcTemplate.update("INSERT INTO trade_records (id, owner_id, importer, hs_code, hs_version,"
                            + " pcb_relevance, shipment_date, quantity, quantity_unit, value, currency,"
                            + " origin_country, destination_country, provider, source_record_id, company_id,"
                            + " linked_by, linked_at, imported_at)"
                            + " VALUES (?, ?, ?, '853400', 'HS2022', 'PCB_HS', DATE '2026-10-15', 1000, 'PCS',"
                            + " ?, ?, 'CN', ?, 'CSV_IMPORT', ?, ?, ?, now(), now())",
                    IdWorker.getId(), ownerId, "Budget Importer " + i,
                    hasValue ? new java.math.BigDecimal("100" + i) : null,
                    hasValue ? (i % 4 == 0 ? "USD" : "EUR") : null,
                    i % 2 == 0 ? "DE" : "FR",
                    "SEED-" + i,
                    linked ? companyId : null,
                    linked ? "IMPORTER_DOMAIN" : null);
        }
    }

    /** 播种单条可关联记录并返回字符串 ID。 */
    private String seedOneRecord(String sourceRecordId, String importer) throws Exception {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO trade_records (id, owner_id, importer, hs_code, hs_version,"
                        + " pcb_relevance, shipment_date, provider, source_record_id, imported_at)"
                        + " VALUES (?, ?, ?, '853400', 'HS2022', 'PCB_HS', DATE '2026-10-15', 'CSV_IMPORT', ?, now())",
                id, ownerId, importer, sourceRecordId);
        return String.valueOf(id);
    }

    private int count(String table) {
        Integer value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }
}
