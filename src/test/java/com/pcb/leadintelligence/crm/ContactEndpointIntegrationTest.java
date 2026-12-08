package com.pcb.leadintelligence.crm;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.crm.mapper.ContactImportBatchMapper;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.persistence.mapper.IdempotencyRecordMapper;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J07 联系人模块端点的端到端证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖 {@code TASKS.md} API-06.01～API-06.03 与 {@code TEST-PLAN.md} 的 Q-08～Q-11、Q-15、Q-19、Q-31、Q-32：
 * 列表分页与 stats 冻结口径、联系资格（contactability）派生、创建/编辑校验与冲突、
 * 乐观锁、归档与恢复、CSV 预检行号与公式注入、批量导入的幂等重放与冲突、跨 Owner 归属隔离。
 *
 * <p><b>为什么不 mock 数据库</b>：邮箱唯一性是部分唯一索引（{@code WHERE archived_at IS NULL}）提供的，
 * 乐观锁是条件 UPDATE 的行数提供的，幂等是 {@code idempotency_records} 的认领提供的——
 * 内存替身只能测出「代码调用了某个方法」，测不出这些性质。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ContactEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j07_contacts_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "contact-owner-a@example.invalid";
    private static final String OWNER_B_EMAIL = "contact-owner-b@example.invalid";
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
        registry.add("app.auth.login-limit.max-attempts", () -> "100");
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
    private ContactMapper contactMapper;

    @Autowired
    private ContactImportBatchMapper importBatchMapper;

    @Autowired
    private AuditEventMapper auditEventMapper;

    @Autowired
    private IdempotencyRecordMapper idempotencyRecordMapper;

    @Autowired
    private AuthSessionMapper authSessionMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        contactMapper.delete(null);
        importBatchMapper.delete(null);
        idempotencyRecordMapper.delete(null);
        companySourceMapper.delete(null);
        companyMapper.delete(null);
        auditEventMapper.delete(null);
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        seedOwner(OWNER_A_EMAIL);
        seedOwner(OWNER_B_EMAIL);
    }

    // ------------------------------------------------------------ 列表与 stats（Q-31）

    @Test
    void listPaginationIsIndependentOfStatsAndBucketsByContactability() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://bucket.example", "Bucket Co");
        // OK（VALID）
        createContact(token, companyId, "{\"fullName\":\"Ada Valid\",\"email\":\"ada@bucket.example\","
                + "\"emailStatus\":\"VALID\",\"source\":\"MANUAL\"}");
        // UNVERIFIED（默认邮箱状态）
        createContact(token, companyId, "{\"fullName\":\"Uma Unverified\",\"email\":\"uma@bucket.example\","
                + "\"source\":\"MANUAL\"}");
        // BLOCKED（INVALID）
        createContact(token, companyId, "{\"fullName\":\"Bo Invalid\",\"email\":\"bo@bucket.example\","
                + "\"emailStatus\":\"INVALID\",\"source\":\"MANUAL\"}");
        // NO_EMAIL
        createContact(token, companyId, "{\"fullName\":\"Nora Noemail\",\"source\":\"MANUAL\"}");

        MvcResult result = list(token, "1", "1", null);
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        // size=1：只回 1 条记录，但 stats 覆盖全集。
        assertThat(data.path("records").size()).isEqualTo(1);
        assertThat(data.path("total").asInt()).isEqualTo(4);
        JsonNode stats = data.path("stats");
        assertThat(stats.path("total").asInt()).isEqualTo(4);
        assertThat(stats.path("contactable").asInt()).isEqualTo(1);
        assertThat(stats.path("unverified").asInt()).isEqualTo(1);
        assertThat(stats.path("blocked").asInt()).isEqualTo(1);
        assertThat(stats.path("noEmail").asInt()).isEqualTo(1);
        assertThat(stats.path("archived").asInt()).isEqualTo(0);

        // 翻页不改变统计口径。
        JsonNode second = json(list(token, "2", "2", null)).path("data");
        assertThat(second.path("records").size()).isEqualTo(2);
        assertThat(second.path("stats").path("total").asInt()).isEqualTo(4);
    }

    @Test
    void listFiltersCoverStatusSourceJobTitleAndKeyword() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://filter.example", "Filter Co");
        createContact(token, companyId, "{\"fullName\":\"Ana Buyer\",\"email\":\"ana@filter.example\","
                + "\"jobTitle\":\"Purchasing Manager\",\"source\":\"WEBSITE\"}");
        createContact(token, companyId, "{\"fullName\":\"Bob Mason\",\"email\":\"bob@filter.example\","
                + "\"jobTitle\":\"Line Operator\",\"source\":\"CSV_IMPORT\"}");
        createContact(token, companyId, "{\"fullName\":\"Cid Silent\",\"source\":\"MANUAL\"}");

        // status=NONE：无邮箱。
        assertThat(records(listWith(token, "status=NONE")).size()).isEqualTo(1);
        // jobTitle=OTHER：不在冻结职位清单内。
        JsonNode other = records(listWith(token, "jobTitle=OTHER"));
        assertThat(other.size()).isEqualTo(2);
        // source=WEBSITE。
        assertThat(records(listWith(token, "source=WEBSITE")).size()).isEqualTo(1);
        // contactability=NO_EMAIL。
        assertThat(records(listWith(token, "contactability=NO_EMAIL")).size()).isEqualTo(1);
        // keyword 匹配公司名。
        assertThat(records(listWith(token, "keyword=Filter")).size()).isEqualTo(3);
        // 空字符串参数一律视为未传（D-M1-17）。
        assertThat(records(listWith(token, "keyword=&source=&status=&contactability=")).size()).isEqualTo(3);
    }

    @Test
    void listRejectsUnsupportedSortPageSizeAndEnum() throws Exception {
        String token = login(OWNER_A_EMAIL);
        assertThat(statusOf(list(token, "1", "10", "companyName,asc"))).isEqualTo(200);
        assertThat(statusOf(list(token, "1", "10", "unknownField,asc"))).isEqualTo(422);
        assertThat(statusOf(list(token, "1", "101", null))).isEqualTo(422);
        assertThat(statusOf(listWith(token, "source=TELEPATHY"))).isEqualTo(422);
        assertThat(statusOf(listWith(token, "contactability=MAYBE"))).isEqualTo(422);
    }

    // ------------------------------------------------------------ 创建校验（Q-08）

    @Test
    void createDerivesNameAndContactabilityAndReturnsRow() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://create.example", "Create Co");
        MvcResult result = createContact(token, companyId,
                "{\"firstName\":\"Anna\",\"lastName\":\"Weber\",\"jobTitle\":\"Purchasing Manager\","
                        + "\"email\":\"Anna.Weber@Create.example\",\"source\":\"WEBSITE\","
                        + "\"sourceUrl\":\"https://create.example/contact\"}");
        assertThat(statusOf(result)).isEqualTo(201);
        JsonNode data = json(result).path("data");
        assertThat(json(result).path("code").asInt()).isEqualTo(200);
        assertThat(data.path("fullName").asText()).isEqualTo("Anna Weber");
        // 邮箱归一为小写后落库。
        assertThat(data.path("email").asText()).isEqualTo("anna.weber@create.example");
        assertThat(data.path("emailStatus").asText()).isEqualTo("UNVERIFIED");
        assertThat(data.path("contactability").asText()).isEqualTo("UNVERIFIED");
        assertThat(data.path("sourceLabel").asText()).isEqualTo("Company website contact page");
        assertThat(data.path("version").asInt()).isEqualTo(1);
        assertThat(data.path("archived").asBoolean()).isFalse();
        assertThat(data.path("companyArchived").asBoolean()).isFalse();
        assertThat(data.path("crossCompanyEmail").isArray()).isTrue();
        assertThat(data.path("crossCompanyEmail").size()).isEqualTo(0);
        assertThat(data.path("changes").isArray()).isTrue();
        assertThat(data.path("warnings").isArray()).isTrue();
        // country 缺省继承公司 countryCode。
        assertThat(data.path("country").asText()).isEqualTo("DE");
    }

    @Test
    void createValidatesNameEmailLinkedinAndSource() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://validate.example", "Validate Co");

        // 姓名全空 → 422 fieldErrors.fullName。
        MvcResult noName = createContact(token, companyId,
                "{\"email\":\"x@validate.example\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(noName)).isEqualTo(422);
        assertThat(json(noName).path("details").path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("fullName");

        // 邮箱格式非法 → 422 fieldErrors.email。
        MvcResult badEmail = createContact(token, companyId,
                "{\"fullName\":\"X\",\"email\":\"not-an-email\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(badEmail)).isEqualTo(422);
        assertThat(json(badEmail).path("details").path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("email");

        // LinkedIn 必须是个人/公司主页前缀。
        MvcResult badLinkedin = createContact(token, companyId,
                "{\"fullName\":\"X\",\"linkedinUrl\":\"https://facebook.com/x\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(badLinkedin)).isEqualTo(422);

        // source 只接受 4 个冻结值。
        MvcResult badSource = createContact(token, companyId,
                "{\"fullName\":\"X\",\"source\":\"CARRIER_PIGEON\"}");
        assertThat(statusOf(badSource)).isEqualTo(422);

        // 手工不能写 BOUNCED/UNSUBSCRIBED（投递回执推导）→ 409 STATE_CONFLICT。
        MvcResult bounced = createContact(token, companyId,
                "{\"fullName\":\"X\",\"email\":\"b@validate.example\",\"emailStatus\":\"BOUNCED\","
                        + "\"source\":\"MANUAL\"}");
        assertThat(statusOf(bounced)).isEqualTo(409);
        assertThat(json(bounced).path("details").path("errorKey").asText()).isEqualTo("STATE_CONFLICT");
    }

    @Test
    void createRejectsUnknownAndArchivedCompany() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult unknown = createContact(token, "99999999", "{\"fullName\":\"X\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(unknown)).isEqualTo(404);

        String companyId = createCompany(token, "https://archived-company.example", "Archived Co");
        archiveCompany(token, companyId);
        MvcResult archived = createContact(token, companyId,
                "{\"fullName\":\"X\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(archived)).isEqualTo(409);
        assertThat(json(archived).path("details").path("errorKey").asText()).isEqualTo("COMPANY_ARCHIVED");
    }

    // ------------------------------------------------------------ 邮箱唯一性（Q-09）

    @Test
    void duplicateEmailIsScopedToCompanyAndCrossCompanyIsOnlyAWarning() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String first = createCompany(token, "https://dup-a.example", "Dup A");
        String second = createCompany(token, "https://dup-b.example", "Dup B");

        MvcResult created = createContact(token, first,
                "{\"fullName\":\"Dana Duplicate\",\"email\":\"dana@shared.example\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(created)).isEqualTo(201);
        String contactId = json(created).path("data").path("id").asText();

        // 同公司同邮箱（大小写不同）→ 409，details.contactId 指向占用者。
        MvcResult duplicate = createContact(token, first,
                "{\"fullName\":\"Dana Again\",\"email\":\"DANA@shared.example\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(duplicate)).isEqualTo(409);
        JsonNode details = json(duplicate).path("details");
        assertThat(details.path("errorKey").asText()).isEqualTo("DUPLICATE_CONTACT_EMAIL");
        assertThat(details.path("contactId").asText()).isEqualTo(contactId);

        // 不同公司同邮箱是合法业务场景（D-M1-22），只提示不阻断。
        MvcResult crossCompany = createContact(token, second,
                "{\"fullName\":\"Dana Elsewhere\",\"email\":\"dana@shared.example\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(crossCompany)).isEqualTo(201);
        JsonNode crossData = json(crossCompany).path("data");
        assertThat(crossData.path("warnings").size()).isEqualTo(1);
        assertThat(crossData.path("crossCompanyEmail").size()).isEqualTo(1);
        assertThat(crossData.path("crossCompanyEmail").get(0).asText()).isEqualTo(first);

        // 归档后同一邮箱可再次录入（部分唯一索引不占位）。
        assertThat(statusOf(deleteWith("/api/v1/contacts/" + contactId, token))).isEqualTo(200);
        MvcResult reused = createContact(token, first,
                "{\"fullName\":\"Dana Reused\",\"email\":\"dana@shared.example\",\"source\":\"MANUAL\"}");
        assertThat(statusOf(reused)).isEqualTo(201);
    }

    // ------------------------------------------------------------ 详情与归属（Q-10）

    @Test
    void detailIsOwnerScopedAndUnknownIdIs404() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        String tokenB = login(OWNER_B_EMAIL);
        String companyId = createCompany(tokenA, "https://owner.example", "Owner Co");
        String contactId = json(createContact(tokenA, companyId,
                "{\"fullName\":\"Owner Only\",\"email\":\"only@owner.example\",\"source\":\"MANUAL\"}"))
                .path("data").path("id").asText();

        assertThat(statusOf(getWith("/api/v1/contacts/" + contactId, tokenA))).isEqualTo(200);
        // 另一个 Owner 看不到，也不是 403 泄露存在性——统一 404。
        assertThat(statusOf(getWith("/api/v1/contacts/" + contactId, tokenB))).isEqualTo(404);
        assertThat(statusOf(getWith("/api/v1/contacts/not-a-number", tokenA))).isEqualTo(404);
        // 未认证 401。
        assertThat(statusOf(getWith("/api/v1/contacts/" + contactId, null))).isEqualTo(401);
    }

    @Test
    void companyContactsEndpointHasNoStatsAndRequiresParent() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://parent.example", "Parent Co");
        createContact(token, companyId,
                "{\"fullName\":\"Paula Parent\",\"email\":\"paula@parent.example\",\"source\":\"MANUAL\"}");

        MvcResult result = mockMvc.perform(get("/api/v1/companies/{id}/contacts", companyId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(result).path("data");
        assertThat(data.path("records").size()).isEqualTo(1);
        assertThat(data.path("total").asInt()).isEqualTo(1);
        // 契约 ContactPage 没有 stats 字段；null 被 Jackson non_null 策略省略，故「不存在」也是合规的。
        assertThat(data.hasNonNull("stats")).isFalse();

        // 父公司不存在 → 404（而不是空列表）。
        assertThat(statusOf(mockMvc.perform(get("/api/v1/companies/{id}/contacts", "99999999")
                        .header("Authorization", "Bearer " + token)).andReturn())).isEqualTo(404);
    }

    // ------------------------------------------------------------ 编辑并发与归档（Q-10、Q-11）

    @Test
    void updateUsesOptimisticLockAndReportsOnlyRealChanges() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://update.example", "Update Co");
        String contactId = json(createContact(token, companyId,
                "{\"fullName\":\"Uma Update\",\"email\":\"uma@update.example\",\"source\":\"MANUAL\"}"))
                .path("data").path("id").asText();

        MvcResult updated = update(token, contactId,
                "{\"version\":1,\"fields\":{\"jobTitle\":\"Purchasing Manager\",\"department\":\"Sourcing\"}}");
        assertThat(statusOf(updated)).isEqualTo(200);
        JsonNode data = json(updated).path("data");
        assertThat(data.path("version").asInt()).isEqualTo(2);
        assertThat(data.path("jobTitle").asText()).isEqualTo("Purchasing Manager");
        assertThat(data.path("changes").size()).isEqualTo(2);
        assertThat(data.path("changes").get(0).path("field").asText()).isEqualTo("jobTitle");
        assertThat(data.path("changes").get(0).path("before").isNull()).isTrue();
        assertThat(data.path("changes").get(0).path("after").asText()).isEqualTo("Purchasing Manager");

        // 旧版本号再提交 → 409 STALE_VERSION，details.currentVersion 给出真实版本。
        MvcResult stale = update(token, contactId, "{\"version\":1,\"fields\":{\"jobTitle\":\"Other\"}}");
        assertThat(statusOf(stale)).isEqualTo(409);
        assertThat(json(stale).path("details").path("errorKey").asText()).isEqualTo("STALE_VERSION");
        assertThat(json(stale).path("details").path("currentVersion").asInt()).isEqualTo(2);

        // 缺 version → 422。
        assertThat(statusOf(update(token, contactId, "{\"fields\":{\"jobTitle\":\"No Version\"}}"))).isEqualTo(422);
        // 改成同公司已占用的邮箱 → 409 DUPLICATE_CONTACT_EMAIL。
        createContact(token, companyId,
                "{\"fullName\":\"Other Holder\",\"email\":\"holder@update.example\",\"source\":\"MANUAL\"}");
        MvcResult duplicate = update(token, contactId,
                "{\"version\":2,\"fields\":{\"email\":\"holder@update.example\"}}");
        assertThat(statusOf(duplicate)).isEqualTo(409);
        assertThat(json(duplicate).path("details").path("errorKey").asText())
                .isEqualTo("DUPLICATE_CONTACT_EMAIL");
    }

    @Test
    void archivedContactRejectsUpdateAndArchivesIdempotently() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String companyId = createCompany(token, "https://archive.example", "Archive Co");
        String contactId = json(createContact(token, companyId,
                "{\"fullName\":\"Archie Archive\",\"email\":\"archie@archive.example\",\"source\":\"MANUAL\"}"))
                .path("data").path("id").asText();

        MvcResult archived = mockMvc.perform(delete("/api/v1/contacts/{id}", contactId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode archivedData = json(archived).path("data");
        assertThat(archivedData.path("id").asText()).isEqualTo(contactId);
        // 契约 ContactArchiveResult.stoppedTasks 恒 0（M1 没有可停的发送任务）。
        assertThat(archivedData.path("stoppedTasks").asInt()).isEqualTo(0);

        // 重复归档 → 409 STATE_CONFLICT。
        MvcResult again = mockMvc.perform(delete("/api/v1/contacts/{id}", contactId)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(statusOf(again)).isEqualTo(409);
        assertThat(json(again).path("details").path("errorKey").asText()).isEqualTo("STATE_CONFLICT");

        // 归档后编辑 → 409 CONTACT_ARCHIVED。
        MvcResult updateArchived = update(token, contactId,
                "{\"version\":2,\"fields\":{\"jobTitle\":\"Late\"}}");
        assertThat(statusOf(updateArchived)).isEqualTo(409);
        assertThat(json(updateArchived).path("details").path("errorKey").asText())
                .isEqualTo("CONTACT_ARCHIVED");

        // 归档后 contactability=ARCHIVED，且 archived tab 能看到。
        JsonNode detail = json(mockMvc.perform(get("/api/v1/contacts/{id}", contactId)
                .header("Authorization", "Bearer " + token)).andReturn()).path("data");
        assertThat(detail.path("archived").asBoolean()).isTrue();
        assertThat(detail.path("contactability").asText()).isEqualTo("ARCHIVED");
        assertThat(records(listWith(token, "archived=1")).size()).isEqualTo(1);
        assertThat(records(listWith(token, "archived=0")).size()).isEqualTo(0);

        // 恢复 → 200 且回到未归档。
        MvcResult restored = mockMvc.perform(post("/api/v1/contacts/{id}/restore", contactId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(restored).path("data").path("archived").asBoolean()).isFalse();

        // 未归档再调恢复 → 409 STATE_CONFLICT。
        MvcResult restoreAgain = mockMvc.perform(post("/api/v1/contacts/{id}/restore", contactId)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(statusOf(restoreAgain)).isEqualTo(409);
    }

    @Test
    void companyDoNotContactMakesContactsBlocked() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long companyId = seedCompany(ownerId, "https://dnc.example", "Dnc Co", "DO_NOT_CONTACT");
        String id = String.valueOf(companyId);
        JsonNode row = json(createContact(token, id,
                "{\"fullName\":\"Dee Blocked\",\"email\":\"dee@dnc.example\",\"emailStatus\":\"VALID\","
                        + "\"source\":\"MANUAL\"}")).path("data");
        assertThat(row.path("contactability").asText()).isEqualTo("BLOCKED");
    }

    // ------------------------------------------------------------ CSV 预检（Q-15）

    @Test
    void importPreviewReportsRowsFromTwoAndFreezesCsvSemantics() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://csv.example", "Csv Co");

        String body = "{\"fileName\":\"contacts.csv\",\"source\":\"CSV_IMPORT\",\"license\":\"licensed list\","
                + "\"rows\":["
                // 第 2 行：合法（含协议与 www 前缀的域名也归一后匹配）
                + "{\"company_domain\":\"https://www.csv.example/contact\",\"full_name\":\"Valid One\","
                + "\"email\":\"one@csv.example\",\"job_title\":\"Purchasing Manager\"},"
                // 第 3 行：公式注入
                + "{\"company_domain\":\"csv.example\",\"full_name\":\"=HYPERLINK(1)\","
                + "\"email\":\"two@csv.example\"},"
                // 第 4 行：域名无匹配公司
                + "{\"company_domain\":\"nowhere.example\",\"full_name\":\"Lost Four\"},"
                // 第 5 行：姓名缺失
                + "{\"company_domain\":\"csv.example\",\"email\":\"five@csv.example\"},"
                // 第 6 行：邮箱格式非法
                + "{\"company_domain\":\"csv.example\",\"full_name\":\"Six Six\",\"email\":\"nope\"}"
                + "]}";
        MvcResult result = mockMvc.perform(post("/api/v1/contacts/import-preview")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(result).path("data");
        assertThat(data.path("rows").asInt()).isEqualTo(5);
        assertThat(data.path("create").asInt()).isEqualTo(1);
        JsonNode invalid = data.path("invalid");
        assertThat(invalid.size()).isEqualTo(4);
        // 数据行行号从 2 起（表头占第 1 行）。
        assertThat(invalid.get(0).path("row").asInt()).isEqualTo(3);
        assertThat(invalid.get(0).path("message").asText()).contains("Formula-like value");
        assertThat(invalid.get(1).path("row").asInt()).isEqualTo(4);
        assertThat(invalid.get(1).path("message").asText()).contains("No active company with domain");
        assertThat(invalid.get(2).path("row").asInt()).isEqualTo(5);
        assertThat(invalid.get(3).path("row").asInt()).isEqualTo(6);
        // warnings 是字符串数组（契约），sample 是对象数组。
        assertThat(data.path("warnings").isArray()).isTrue();
        assertThat(data.path("sample").get(0).path("row").asInt()).isEqualTo(2);
        assertThat(data.path("sample").get(0).path("fullName").asText()).isEqualTo("Valid One");
        assertThat(data.path("sample").get(0).path("company").asText()).isEqualTo("Csv Co");
    }

    @Test
    void importRequiresSourceLicenseAndFileName() throws Exception {
        String token = login(OWNER_A_EMAIL);
        String missingSource = "{\"fileName\":\"a.csv\",\"license\":\"x\",\"rows\":[]}";
        assertThat(statusOf(preview(token, missingSource))).isEqualTo(422);
        String missingLicense = "{\"fileName\":\"a.csv\",\"source\":\"CSV_IMPORT\",\"rows\":[]}";
        assertThat(statusOf(preview(token, missingLicense))).isEqualTo(422);
        String missingFileName = "{\"source\":\"CSV_IMPORT\",\"license\":\"x\",\"rows\":[]}";
        assertThat(statusOf(preview(token, missingFileName))).isEqualTo(422);
        // 空 rows 不报错，但要给出提示。
        String empty = "{\"fileName\":\"a.csv\",\"source\":\"CSV_IMPORT\",\"license\":\"x\",\"rows\":[]}";
        JsonNode data = json(preview(token, empty)).path("data");
        assertThat(data.path("rows").asInt()).isEqualTo(0);
        assertThat(data.path("warnings").size()).isEqualTo(1);
    }

    // ------------------------------------------------------------ 批量导入幂等（Q-15、D-M1-21）

    @Test
    void batchImportCreatesRowsAndReplaysSameKey() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://batch.example", "Batch Co");

        String body = "{\"fileName\":\"batch.csv\",\"source\":\"CSV_IMPORT\",\"license\":\"licensed list\","
                + "\"rows\":["
                + "{\"company_domain\":\"batch.example\",\"full_name\":\"Batch One\",\"email\":\"one@batch.example\"},"
                + "{\"company_domain\":\"batch.example\",\"full_name\":\"Batch Two\",\"email\":\"two@batch.example\"},"
                + "{\"company_domain\":\"missing.example\",\"full_name\":\"Batch Three\"}"
                + "]}";
        MvcResult first = batchImport(token, "key-1", body);
        assertThat(statusOf(first)).isEqualTo(201);
        JsonNode firstData = json(first).path("data");
        assertThat(firstData.path("created").asInt()).isEqualTo(2);
        assertThat(firstData.path("failed").asInt()).isEqualTo(1);
        assertThat(firstData.path("status").asText()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(firstData.path("replayed").asBoolean()).isFalse();
        String batchId = firstData.path("id").asText();

        // 同键同体：不重复落库，返回原批次并标 replayed:true。
        MvcResult replay = batchImport(token, "key-1", body);
        assertThat(statusOf(replay)).isEqualTo(201);
        JsonNode replayData = json(replay).path("data");
        assertThat(replayData.path("id").asText()).isEqualTo(batchId);
        assertThat(replayData.path("created").asInt()).isEqualTo(2);
        assertThat(replayData.path("replayed").asBoolean()).isTrue();
        assertThat(records(listWith(token, "companyId=" + firstCompanyId(token))).size()).isEqualTo(2);

        // 同键异体 → 409 IDEMPOTENCY_CONFLICT。
        String otherBody = body.replace("Batch One", "Batch Changed");
        MvcResult conflict = batchImport(token, "key-1", otherBody);
        assertThat(statusOf(conflict)).isEqualTo(409);
        assertThat(json(conflict).path("details").path("errorKey").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        // 缺幂等键 → 422。
        assertThat(statusOf(batchImport(token, null, body))).isEqualTo(422);
    }

    @Test
    void batchImportAcceptsKeyFromBodyFallback() throws Exception {
        String token = login(OWNER_A_EMAIL);
        createCompany(token, "https://fallback.example", "Fallback Co");
        String body = "{\"fileName\":\"f.csv\",\"source\":\"CSV_IMPORT\",\"license\":\"x\","
                + "\"idempotencyKey\":\"body-key\",\"rows\":["
                + "{\"company_domain\":\"fallback.example\",\"full_name\":\"Fall Back\"}]}";
        MvcResult first = batchImport(token, null, body);
        assertThat(statusOf(first)).isEqualTo(201);
        MvcResult replay = batchImport(token, null, body);
        assertThat(json(replay).path("data").path("replayed").asBoolean()).isTrue();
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

    private String createCompany(String token, String website, String name) throws Exception {
        String body = "{\"companyName\":\"" + name + "\",\"website\":\"" + website + "\","
                + "\"countryCode\":\"DE\",\"sourceNote\":\"manual\"}";
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result).path("data").path("id").asText();
    }

    private long seedCompany(long ownerId, String website, String name, String leadStatus) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(ownerId);
        company.setCompanyName(name);
        company.setWebsite(website);
        company.setDomain(website.replace("https://", ""));
        company.setCountryCode("DE");
        company.setLeadStatus(leadStatus);
        company.setState("active");
        company.setVersion(0L);
        company.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        company.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        companyMapper.insert(company);
        return company.getId();
    }

    private long ownerIdOf(String email) {
        return accountMapper.selectList(null).stream()
                .filter(account -> email.equals(account.getEmail()))
                .findFirst()
                .orElseThrow()
                .getOwnerId();
    }

    private void archiveCompany(String token, String companyId) throws Exception {
        mockMvc.perform(delete("/api/v1/companies/{id}", companyId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"cleanup\"}"))
                .andExpect(status().isOk());
    }

    private MvcResult createContact(String token, String companyId, String fieldsJson) throws Exception {
        String body = fieldsJson.startsWith("{")
                ? "{\"companyId\":\"" + companyId + "\"," + fieldsJson.substring(1)
                : fieldsJson;
        return mockMvc.perform(post("/api/v1/contacts")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private MvcResult getWith(String url, String token) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url);
        if (token != null) {
            request = request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request).andReturn();
    }

    private MvcResult deleteWith(String url, String token) throws Exception {
        return mockMvc.perform(delete(url).header("Authorization", "Bearer " + token)).andReturn();
    }

    private MvcResult update(String token, String contactId, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/contacts/{id}", contactId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private MvcResult preview(String token, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/contacts/import-preview")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private MvcResult batchImport(String token, String key, String body) throws Exception {
        var request = post("/api/v1/contacts/batch-import")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request = request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request).andReturn();
    }

    private MvcResult list(String token, String page, String size, String sort) throws Exception {
        StringBuilder query = new StringBuilder("page=").append(page).append("&size=").append(size);
        if (sort != null) {
            query.append("&sort=").append(sort);
        }
        return mockMvc.perform(get("/api/v1/contacts?" + query)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private MvcResult listWith(String token, String extraQuery) throws Exception {
        return mockMvc.perform(get("/api/v1/contacts?page=1&size=100&" + extraQuery)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private JsonNode records(MvcResult result) throws Exception {
        return json(result).path("data").path("records");
    }

    private String firstCompanyId(String token) throws Exception {
        return json(mockMvc.perform(get("/api/v1/companies?page=1&size=1")
                        .header("Authorization", "Bearer " + token)).andReturn())
                .path("data").path("records").get(0).path("id").asText();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private int statusOf(MvcResult result) {
        return result.getResponse().getStatus();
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
