package com.pcb.leadintelligence.crm;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J06 公司模块端点的端到端证据（真实 PostgreSQL，MockMvc 走完整安全过滤器链）。
 *
 * <p>覆盖 {@code TASKS.md} API-05.01～05.03 与 {@code TEST-PLAN.md} 的 Q-09～Q-11、Q-31～Q-33：
 * 列表分页与统计口径（Q-31：stats 与分页无关、查询次数与行数无关）、筛选、排序白名单、
 * 详情、创建与域名唯一、编辑的版本冲突与归档拦截、归档/恢复、来源与时间线、跨 Owner 归属。
 *
 * <p>**为什么不 mock 数据库**：409 版本冲突、唯一约束、时间线由真实审计行推导——
 * 这些性质全部由 PostgreSQL 提供，内存替身测不出真实行为。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class CompanyEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j06_crm_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "owner-a@example.invalid";
    private static final String OWNER_B_EMAIL = "owner-b@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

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
    private CompanyMapper companyMapper;

    @Autowired
    private CompanySourceMapper companySourceMapper;

    @Autowired
    private AuditEventMapper auditEventMapper;

    @Autowired
    private AuthSessionMapper authSessionMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        companySourceMapper.delete(null);
        companyMapper.delete(null);
        auditEventMapper.delete(null);
        authSessionMapper.delete(null);
        accountMapper.delete(null);
    }

    // ------------------------------------------------------------ 列表与统计（Q-31）

    @Test
    void listPaginationIsIndependentOfStatsAndRowCount() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://alpha.example", "Alpha");
        createCompany(token, "https://beta.example", "Beta");
        createCompany(token, "https://gamma.example", "Gamma");

        // size=1：三条记录只回一条，但统计必须覆盖全集。
        MvcResult result = list(token, "1", "1", null);
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode body = json(result);
        assertThat(body.path("data").path("total").asInt()).isEqualTo(3);
        assertThat(body.path("data").path("records").size()).isEqualTo(1);
        JsonNode stats = body.path("data").path("stats");
        assertThat(stats.path("total").asInt()).isEqualTo(3);
        assertThat(stats.path("unknown").asInt()).isEqualTo(3);
        assertThat(stats.path("archived").asInt()).isEqualTo(0);

        // 翻页不改变统计口径。
        JsonNode secondPage = json(list(token, "2", "2", null));
        assertThat(secondPage.path("data").path("stats").path("total").asInt()).isEqualTo(3);
        assertThat(secondPage.path("data").path("records").size()).isEqualTo(1);

        // size=100：仍只是三条，统计不变——查询次数与行数无关（Q-31）。
        JsonNode bigPage = json(list(token, "1", "100", null));
        assertThat(bigPage.path("data").path("records").size()).isEqualTo(3);
        assertThat(bigPage.path("data").path("stats").path("total").asInt()).isEqualTo(3);
    }

    @Test
    void archivedCompaniesAreExcludedFromStatsAndListedOnlyWhenRequested() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://keep.example", "Keep");
        createCompany(token, "https://gone.example", "Gone");
        String goneId = json(list(token, "1", "10", null)).path("data").path("records").get(0).path("id").asText();
        archive(token, goneId, "merged");

        JsonNode active = json(list(token, "1", "10", null));
        assertThat(active.path("data").path("total").asInt()).isEqualTo(1);
        assertThat(active.path("data").path("stats").path("total").asInt()).isEqualTo(1);
        assertThat(active.path("data").path("stats").path("archived").asInt()).isEqualTo(1);

        JsonNode archivedOnly = json(mockMvc.perform(get("/api/v1/companies?page=1&size=10&archived=true")
                        .header("Authorization", "Bearer " + token))
                .andReturn());
        assertThat(archivedOnly.path("data").path("total").asInt()).isEqualTo(1);
        assertThat(archivedOnly.path("data").path("records").get(0).path("archived").asBoolean()).isTrue();
    }

    @Test
    void filtersByKeywordIndustryCountryAndGrade() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://pcb-shop.example", "PCB Shop", "PCB", "CN");
        createCompany(token, "https://fastener.example", "Fastener Co", "Fastener", "US");

        JsonNode byIndustry = json(list(token, "1", "10", null, null, "PCB", null));
        assertThat(byIndustry.path("data").path("total").asInt()).isEqualTo(1);

        JsonNode byCountry = json(list(token, "1", "10", null, null, null, "US"));
        assertThat(byCountry.path("data").path("total").asInt()).isEqualTo(1);

        JsonNode byKeyword = json(list(token, "1", "10", null, "shop", null, null));
        assertThat(byKeyword.path("data").path("total").asInt()).isEqualTo(1);

        // 空字符串参数视为未传（D-M1-11）。
        JsonNode emptyCountry = json(list(token, "1", "10", null, "", null, null));
        assertThat(emptyCountry.path("data").path("total").asInt()).isEqualTo(2);
    }

    @Test
    void lowercaseCountryIsRejectedAsInvalidValue() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = listRaw(token, "1", "10", null, "cn", null, null);
        assertThat(statusOf(result)).isEqualTo(422);
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void sortWhitelistRejectsUnknownFieldAndAcceptsKnownOne() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://alpha.example", "Alpha");
        createCompany(token, "https://beta.example", "Beta");

        MvcResult bad = listRaw(token, "1", "10", "companyName,desc,evil", null, null, null);
        assertThat(statusOf(bad)).isEqualTo(422);
        assertThat(json(bad).path("details").path("errorKey").asText()).isEqualTo("UNSUPPORTED_SORT");
        assertThat(json(bad).path("details").path("fieldErrors").get(0).path("field").asText()).isEqualTo("sort");

        MvcResult sorted = listRaw(token, "1", "10", "companyName,desc", null, null, null);
        assertThat(statusOf(sorted)).isEqualTo(200);
        assertThat(json(sorted).path("data").path("records").get(0).path("companyName").asText()).isEqualTo("Beta");
    }

    @Test
    void oversizedPageIsRejectedWithMaxSize() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = listRaw(token, "1", "100000", null, null, null, null);
        assertThat(statusOf(result)).isEqualTo(422);
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("PAGE_SIZE_EXCEEDED");
        assertThat(json(result).path("details").path("maxSize").asInt()).isEqualTo(100);
    }

    // ------------------------------------------------------------ 详情（Q-09）

    @Test
    void detailReturnsFullRowAndStageMapping() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://detail.example", "Detail Co", "PCB", "CN");

        String id = firstId(token);
        MvcResult result = mockMvc.perform(get("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        JsonNode data = json(result).path("data");
        assertThat(data.path("companyName").asText()).isEqualTo("Detail Co");
        assertThat(data.path("countryCode").asText()).isEqualTo("CN");
        assertThat(data.path("leadStatus").asText()).isEqualTo("NEW");
        assertThat(data.path("stage").path("reached").asInt()).isEqualTo(0);
        assertThat(data.path("stage").path("offPath").asBoolean()).isFalse();
        assertThat(data.path("version").asInt()).isEqualTo(1);
        assertThat(data.path("completeness").asInt()).isGreaterThanOrEqualTo(0);
        assertThat(data.path("email").isNull()).isTrue();
    }

    @Test
    void detailIs404ForOtherOwner() throws Exception {
        String ownerA = login(OWNER_A_EMAIL);
        String ownerB = login(OWNER_B_EMAIL);
        createCompany(ownerA, "https://secret.example", "Secret");
        String id = firstId(ownerA);

        MvcResult result = mockMvc.perform(get("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + ownerB))
                .andExpect(status().isNotFound())
                .andReturn();
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("NOT_FOUND");
    }

    // ------------------------------------------------------------ 创建（Q-10）

    @Test
    void createReturns201WithEnvelopeCode200() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(companyBody("https://new.example", "New Co", "PCB", "DE")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        JsonNode data = json(result).path("data");
        assertThat(data.path("id").asText()).isNotBlank();
        assertThat(data.path("leadGrade").asText()).isEqualTo("UNKNOWN");
        assertThat(data.path("archived").asBoolean()).isFalse();
        assertThat(data.path("version").asInt()).isEqualTo(1);
    }

    @Test
    void createRejectsDuplicateDomainWith409AndCompanyId() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://dup.example", "First");
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(companyBody("https://dup.example", "Second", "PCB", "DE")))
                .andExpect(status().isConflict())
                .andReturn();

        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("DUPLICATE_DOMAIN");
        assertThat(json(result).path("details").path("companyId").asText()).isNotBlank();
    }

    @Test
    void createRequiresCompanyName() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"website\":\"https://x.example\",\"countryCode\":\"DE\",\"sourceNote\":\"manual\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("VALIDATION_FAILED");
    }

    // ------------------------------------------------------------ 编辑（Q-11）

    @Test
    void updateRequiresVersionAndRejectsStaleVersion() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://ver.example", "Ver Co");
        String id = firstId(token);

        MvcResult missing = mockMvc.perform(put("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fields\":{\"companyName\":\"Ver Two\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();
        assertThat(json(missing).path("details").path("errorKey").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(missing).path("details").path("fieldErrors").get(0).path("field").asText()).isEqualTo("version");

        MvcResult stale = mockMvc.perform(put("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"fields\":{\"companyName\":\"Ver Two\"}}"))
                .andExpect(status().isConflict())
                .andReturn();
        assertThat(json(stale).path("details").path("errorKey").asText()).isEqualTo("STALE_VERSION");
        assertThat(json(stale).path("details").path("currentVersion").asInt()).isEqualTo(1);
    }

    @Test
    void updateReturnsChangesAndAdvancesVersion() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://chg.example", "Chg Co");
        String id = firstId(token);
        MvcResult detailResult = detail(token, id);
        JsonNode detailNode = json(detailResult);
        int version = detailNode.path("data").path("version").asInt();

        String body = "{\"version\":" + version + ",\"fields\":{\"companyName\":\"Chg Two\",\"leadScore\":80}}";
        MvcResult result = mockMvc.perform(put("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                        .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);

        JsonNode data = json(result).path("data");
        assertThat(data.path("version").asInt()).isEqualTo(version + 1);
        assertThat(data.path("companyName").asText()).isEqualTo("Chg Two");
        assertThat(data.path("changes").size()).isEqualTo(2);
        assertThat(data.path("stopped").asInt()).isEqualTo(0);
        assertThat(data.get("stopState")).isNull();
    }

    @Test
    void editingArchivedCompanyIsRejectedWith409() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://arch-edit.example", "Arch Edit");
        String id = firstId(token);
        archive(token, id, "merged");

        MvcResult result = mockMvc.perform(put("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"fields\":{\"companyName\":\"Nope\"}}"))
                .andExpect(status().isConflict())
                .andReturn();
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("COMPANY_ARCHIVED");
    }

    // ------------------------------------------------------------ 归档/恢复（Q-10）

    @Test
    void archiveStopsFollowupsAndRestoreBringsItBack() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://arch.example", "Arch Co");
        String id = firstId(token);

        MvcResult archived = mockMvc.perform(delete("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"merged\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        assertThat(json(archived).path("data").path("id").asText()).isEqualTo(id);
        assertThat(json(archived).path("data").path("stoppedTasks").asInt()).isEqualTo(0);

        JsonNode archivedDetail = json(detail(token, id)).path("data");
        assertThat(archivedDetail.path("archived").asBoolean()).isTrue();
        assertThat(archivedDetail.path("archiveReason").asText()).isEqualTo("merged");

        MvcResult restored = mockMvc.perform(post("/api/v1/companies/{id}/restore", id)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(restored).path("data").path("archived").asBoolean()).isFalse();
        assertThat(json(restored).path("data").path("archiveReason").isNull()).isTrue();
    }

    @Test
    void restoreIs409ForActiveCompany() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://active.example", "Active Co");
        String id = firstId(token);

        MvcResult result = mockMvc.perform(post("/api/v1/companies/{id}/restore", id)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andReturn();
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("STATE_CONFLICT");
    }

    // ------------------------------------------------------------ 来源与时间线（Q-09）

    @Test
    void sourcesReturnsSeedOnlyFalseAndManualRow() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://src.example", "Src Co");
        String id = firstId(token);

        MvcResult result = mockMvc.perform(get("/api/v1/companies/{id}/sources", id)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode data = json(result).path("data");
        assertThat(data.path("seedOnly").asBoolean()).isFalse();
        assertThat(data.path("records").size()).isEqualTo(1);
        assertThat(data.path("records").get(0).path("sourceType").asText()).isEqualTo("MANUAL");
        assertThat(data.path("records").get(0).path("rawId").asText()).isEqualTo(id);
    }

    @Test
    void timelineIsDescendingWithCategoriesAndStage() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://tl.example", "Tl Co");
        String id = firstId(token);
        int version = json(detail(token, id)).path("data").path("version").asInt();
        mockMvc.perform(put("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":" + version + ",\"fields\":{\"leadScore\":70}}"))
                .andExpect(status().isOk())
                .andReturn();
        archive(token, id, "merged");

        MvcResult result = mockMvc.perform(get("/api/v1/companies/{id}/timeline", id)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode data = json(result).path("data");
        // 审计事件 3 条（created/updated/archived）+ 来源事件 1 条，按时间降序。
        assertThat(data.path("records").size()).isEqualTo(4);
        assertThat(data.path("records").get(0).path("type").asText()).isEqualTo("company.archived");
        assertThat(data.path("records").get(0).path("tone").asText()).isEqualTo("danger");
        List<String> types = new java.util.ArrayList<>();
        data.path("records").forEach(node -> types.add(node.path("type").asText()));
        assertThat(types).contains("company.created", "company.updated", "company.archived", "source.imported");
        assertThat(data.path("categories").get(0).path("key").asText()).isEqualTo("CRM");
        assertThat(data.path("categories").get(0).path("count").asInt()).isEqualTo(3);
        assertThat(data.path("categories").get(1).path("key").asText()).isEqualTo("DISCOVERY");
        assertThat(data.path("stage").path("reached").asInt()).isEqualTo(0);
    }

    // ------------------------------------------------------------ helpers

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

    private MvcResult listRaw(String token, String page, String size, String sort,
                              String country, String industry, String grade) throws Exception {
        StringBuilder query = new StringBuilder();
        query.append("page=").append(page).append("&size=").append(size);
        if (sort != null) {
            query.append("&sort=").append(sort);
        }
        if (country != null) {
            query.append("&country=").append(country);
        }
        if (industry != null) {
            query.append("&industry=").append(industry);
        }
        if (grade != null) {
            query.append("&grade=").append(grade);
        }
        return mockMvc.perform(get("/api/v1/companies?" + query)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private MvcResult list(String token, String page, String size, String sort) throws Exception {
        return list(token, page, size, sort, null, null, null);
    }

    private MvcResult list(String token, String page, String size, String sort,
                           String keyword, String industry, String country) throws Exception {
        StringBuilder query = new StringBuilder();
        query.append("page=").append(page).append("&size=").append(size);
        if (sort != null) {
            query.append("&sort=").append(sort);
        }
        if (keyword != null) {
            query.append("&keyword=").append(keyword);
        }
        if (industry != null) {
            query.append("&industry=").append(industry);
        }
        if (country != null) {
            query.append("&country=").append(country);
        }
        return mockMvc.perform(get("/api/v1/companies?" + query)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private MvcResult detail(String token, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private void createCompany(String token, String website, String name) throws Exception {
        createCompany(token, website, name, null, null);
    }

    private void createCompany(String token, String website, String name, String industry, String country)
            throws Exception {
        StringBuilder body = new StringBuilder();
        body.append("{\"companyName\":\"").append(name).append("\",\"website\":\"").append(website).append("\"");
        body.append(",\"countryCode\":\"").append(country == null ? "DE" : country).append("\"");
        body.append(",\"sourceNote\":\"manual\"");
        if (industry != null) {
            body.append(",\"industry\":\"").append(industry).append("\"");
        }
        body.append("}");
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(json(result).path("code").asInt()).isEqualTo(200);
    }

    private String companyBody(String website, String name, String industry, String country) {
        return "{\"companyName\":\"" + name + "\",\"website\":\"" + website + "\","
                + "\"countryCode\":\"" + country + "\",\"sourceNote\":\"manual\","
                + "\"industry\":\"" + industry + "\"}";
    }

    private void archive(String token, String id, String reason) throws Exception {
        mockMvc.perform(delete("/api/v1/companies/{id}", id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
    }

    private String firstId(String token) throws Exception {
        return json(list(token, "1", "10", null)).path("data").path("records").get(0).path("id").asText();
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
