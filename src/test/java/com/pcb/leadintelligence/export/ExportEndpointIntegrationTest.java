package com.pcb.leadintelligence.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.crm.dto.CompanyCreatePayload;
import com.pcb.leadintelligence.crm.dto.CompanyUpdatePayload;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J10 授权导出的端到端证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖 J10 完成标准：列白名单（CSV/JSON 均不含凭据列）、跨 Owner 隔离、筛选语义保持、
 * CSV UTF-8 BOM、公式注入防护、游标分批读取（app.settings.export-batch-size=2）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ExportEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j10_export_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "export-a@example.invalid";
    private static final String OWNER_B_EMAIL = "export-b@example.invalid";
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
        // 分批读取证据：batch size=2，多行数据会走多批 keyset 读取。
        registry.add("app.settings.export-batch-size", () -> "2");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CompanyMapper companyMapper;

    @Autowired
    private ContactMapper contactMapper;

    @Autowired
    private CompanySourceMapper companySourceMapper;

    @Autowired
    private AuditEventMapper auditEventMapper;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private AuthSessionMapper authSessionMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        authSessionMapper.delete(null);
        contactMapper.delete(null);
        companySourceMapper.delete(null);
        companyMapper.delete(null);
        auditEventMapper.delete(null);
        accountMapper.delete(null);
    }

    @Test
    void registryListsOnlyWhitelistedDatasetsWithRowCounts() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "Alpha PCB", "alpha.example.invalid");
        createCompany(token, "Bravo Circuits", "bravo.example.invalid");
        createCompany(token, "Charco PCB", "charco.example.invalid");

        MvcResult result = mockMvc.perform(get("/api/v1/exports/datasets")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.isArray()).isTrue();
        assertThat(data.size()).isEqualTo(2);
        JsonNode companies = data.get(0);
        assertThat(companies.path("dataset").asText()).isEqualTo("companies");
        assertThat(companies.path("columns").size()).isEqualTo(8);
        assertThat(companies.path("filterableColumns").size()).isEqualTo(5);
        assertThat(companies.path("rowCount").asLong()).isEqualTo(3L);
        assertThat(data.get(1).path("dataset").asText()).isEqualTo("contacts");
    }

    @Test
    void unknownDatasetIsRejected() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = mockMvc.perform(get("/api/v1/exports/datasets/emails")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(400);
        assertThat(json(result).path("code").asInt()).isEqualTo(400);
    }

    @Test
    void companiesExportIsWhitelistedAndIsolatedPerOwner() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        String tokenB = login(OWNER_B_EMAIL);

        long a1 = createCompany(tokenA, "Alpha PCB", "alpha.example.invalid");
        long a2 = createCompany(tokenA, "Bravo Circuits", "bravo.example.invalid");
        long a3 = createCompany(tokenA, "Charco PCB", "charco.example.invalid");
        createCompany(tokenB, "Beta PCB", "beta.example.invalid");

        // Owner A 只看到自己的公司（跨 Owner 拒绝）。
        MvcResult a = exportJson(tokenA, "companies");
        assertThat(statusOf(a)).isEqualTo(200);
        JsonNode aData = json(a).path("data");
        assertThat(aData.path("dataset").asText()).isEqualTo("companies");
        assertThat(aData.path("records").size()).isEqualTo(3);
        assertThat(aData.path("total").asLong()).isEqualTo(3);
        // 列白名单：15 列，无凭据列。
        assertThat(columnsOf(aData)).containsExactly(
                "id", "companyName", "domain", "countryCode", "leadStatus", "leadGrade",
                "source", "sourceLabel", "email", "region", "revenuePeriod", "revenueSource",
                "completeness", "archivedAt", "createdAt");
        assertThat(columnsOf(aData)).doesNotContain("apiKey", "api_key", "secret", "password");
        assertThat(a.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("apiKey");
        // 行数据只含白名单列。
        JsonNode record = aData.path("records").get(0);
        List<String> recordColumns = new java.util.ArrayList<>();
        record.fieldNames().forEachRemaining(recordColumns::add);
        assertThat(recordColumns).containsExactlyElementsOf(columnsOf(aData));
        assertThat(record.get("companyName").asText()).isNotBlank();
        assertThat(record.get("id").asLong()).isIn(List.of(a1, a2, a3));

        // Owner B 只见自己的公司。
        MvcResult b = exportJson(tokenB, "companies");
        assertThat(json(b).path("data").path("records").size()).isEqualTo(1);
        assertThat(json(b).path("data").path("records").get(0).path("companyName").asText())
                .isEqualTo("Beta PCB");
    }

    @Test
    void leadStatusFilterKeepsColumnCountAndNarrowsRows() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long alpha = createCompany(token, "Alpha PCB", "alpha.example.invalid");
        createCompany(token, "Bravo Circuits", "bravo.example.invalid");
        updateLeadStatus(token, alpha, "CONTACTED");

        MvcResult filtered = exportJson(token, "companies?leadStatus=CONTACTED");
        JsonNode data = json(filtered).path("data");
        assertThat(data.path("records").size()).isEqualTo(1);
        assertThat(columnsOf(data)).hasSize(15);
        assertThat(data.path("total").asLong()).isEqualTo(1);
        assertThat(data.path("records").get(0).path("companyName").asText())
                .isEqualTo("Alpha PCB");

        // 不带筛选 → 全部 2 行（导出保持筛选语义：无筛选=全量）。
        MvcResult unfiltered = exportJson(token, "companies");
        assertThat(json(unfiltered).path("data").path("total").asLong()).isEqualTo(2);
    }

    @Test
    void csvDownloadHasBomAttachmentAndFormulaGuard() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "=cmd|calc!A1", "evil.example.invalid");
        createCompany(token, "Plain PCB", "plain.example.invalid");

        // StreamingResponseBody 走 Spring 异步：perform() 只拿到「已启动」的结果，
        // 必须 asyncDispatch 一次才捕获完整正文（否则只写到表头，行数据还没落盘）。
        MvcResult started = mockMvc.perform(get("/api/v1/exports/datasets/companies/csv")
                        .header("Authorization", "Bearer " + token))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult result = mockMvc.perform(asyncDispatch(started)).andReturn();
        assertThat(statusOf(result)).isEqualTo(200);
        assertThat(result.getResponse().getHeader("Content-Type"))
                .contains("text/csv");
        assertThat(result.getResponse().getHeader("Content-Disposition"))
                .contains("attachment").contains("pcb-companies-");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // UTF-8 BOM：Excel 直接识别 UTF-8，中文列名不乱码。
        assertThat(body.charAt(0)).isEqualTo('\uFEFF');
        assertThat(body).startsWith("\uFEFF");
        // 表头 = 列白名单（15 列）。
        String headerLine = body.substring(1, body.indexOf("\r\n"));
        assertThat(headerLine.split(",")).hasSize(15);
        assertThat(headerLine).contains("\"companyName\"");
        // 公式防护：以 = 开头的内容前缀撇号，退化成文本。
        assertThat(body).contains("\"'=cmd|calc!A1\"");
        // 数据行数 = 2。
        assertThat(body.split("\r\n").length).isEqualTo(3);
    }

    @Test
    void contactsExportIsIsolatedPerOwner() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        String tokenB = login(OWNER_B_EMAIL);
        long alpha = createCompany(tokenA, "Alpha PCB", "alpha.example.invalid");
        long beta = createCompany(tokenB, "Beta PCB", "beta.example.invalid");
        createContact(tokenA, String.valueOf(alpha), "Alice Buyer", "alice@alpha.example.invalid");
        createContact(tokenB, String.valueOf(beta), "Bob Buyer", "bob@beta.example.invalid");

        MvcResult a = exportJson(tokenA, "contacts");
        assertThat(json(a).path("data").path("records").size()).isEqualTo(1);
        assertThat(json(a).path("data").path("records").get(0).path("companyId").asLong())
                .isEqualTo(alpha);
        assertThat(json(a).path("data").path("records").get(0).path("email").asText())
                .contains("@");

        MvcResult b = exportJson(tokenB, "contacts");
        assertThat(json(b).path("data").path("records").size()).isEqualTo(1);
        assertThat(json(b).path("data").path("records").get(0).path("companyId").asLong())
                .isNotEqualTo(alpha);
    }

    @Test
    void unauthenticatedExportIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/exports/datasets/companies"))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(401);
    }

    // ------------------------------------------------------------ helpers

    private MvcResult exportJson(String token, String path) throws Exception {
        return mockMvc.perform(get("/api/v1/exports/datasets/" + path)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private long createCompany(String token, String name, String website) throws Exception {
        CompanyCreatePayload request = new CompanyCreatePayload();
        request.setCompanyName(name);
        request.setWebsite(website);
        request.setCountryCode("US");
        request.setSourceNote("J10 导出测试手工录入");
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result).path("data").path("id").asLong();
    }

    /** 创建联系人（供 contacts 数据集导出隔离测试使用）。 */
    private void createContact(String token, String companyId, String fullName, String email) throws Exception {
        com.pcb.leadintelligence.crm.dto.ContactCreatePayload request =
                new com.pcb.leadintelligence.crm.dto.ContactCreatePayload();
        request.setCompanyId(companyId);
        request.setFullName(fullName);
        request.setEmail(email);
        request.setSource("MANUAL");
        mockMvc.perform(post("/api/v1/contacts")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    /** 把公司 leadStatus 更新为指定值（默认 NEW），供筛选语义测试使用。 */
    private void updateLeadStatus(String token, long companyId, String leadStatus) throws Exception {
        CompanyUpdatePayload payload = new CompanyUpdatePayload();
        payload.setVersion(companyVersion(token, companyId));
        payload.setLeadStatus(leadStatus);
        mockMvc.perform(put("/api/v1/companies/" + companyId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andReturn();
    }

    /** 当前公司乐观锁版本（PUT 要求携带 version）。 */
    private long companyVersion(String token, long companyId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/companies/" + companyId)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        return json(result).path("data").path("version").asLong();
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

    @SuppressWarnings("unused")
    private List<String> columnsOf(JsonNode data) {
        List<String> columns = new java.util.ArrayList<>();
        data.path("columns").forEach(node -> columns.add(node.asText()));
        return columns;
    }

    @BeforeEach
    void seedOwners() {
        seedOwner(OWNER_A_EMAIL);
        seedOwner(OWNER_B_EMAIL);
    }

    private void seedOwner(String email) {
        OwnerAccount account = new OwnerAccount();
        long id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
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
