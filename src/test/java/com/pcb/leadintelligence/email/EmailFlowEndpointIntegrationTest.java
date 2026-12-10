package com.pcb.leadintelligence.email;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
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
 * J13 邮件账号、模板、预览与审批端到端证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖 J13 完成标准：
 * <ul>
 *   <li>SMTP/IMAP 分别可诊断（连接失败逐协议给出状态与消息）；</li>
 *   <li>密钥只写：账号口令只进 credential_vault，响应/日志永不回显；</li>
 *   <li>模板版本账本：内容变更追加不可变版本；</li>
 *   <li>改模板/内容/收件账号后须重新预览并批准：指纹不一致 → STATE_CONFLICT；</li>
 *   <li>未批准（approved=false）→ 422 字段错误；预览过期（废弃审批）→ STATE_CONFLICT；</li>
 *   <li>预检 blocking 项 → 422 字段错误（Chrome 按字段呈现）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class EmailFlowEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j13_email_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "email-a@example.invalid";
    private static final String OWNER_B_EMAIL = "email-b@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String SMTP_PASSWORD = "smtp-secret-password-abcdef";
    private static final String IMAP_PASSWORD = "imap-secret-password-ghijkl";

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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM email_approvals");
        jdbcTemplate.execute("DELETE FROM email_previews");
        jdbcTemplate.execute("DELETE FROM email_template_versions");
        jdbcTemplate.execute("DELETE FROM email_templates");
        jdbcTemplate.execute("DELETE FROM email_accounts");
        jdbcTemplate.execute("DELETE FROM email_suppressions");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        // 种子数据用动态 id，先清联系人与公司（顺序：联系人在前，避免外键阻塞）。
        jdbcTemplate.execute("DELETE FROM contacts WHERE full_name = 'Test Contact'");
        jdbcTemplate.execute("DELETE FROM companies WHERE company_name = 'Test Company'");
    }

    // ---------------------------------------------------------------------
    // 账号：密钥只写 + 逐协议试连
    // ---------------------------------------------------------------------

    @Test
    void creatingAccountStoresCredentialsInVaultAndNeverEchoesThem() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);

        MvcResult created = postJson(token, "/api/v1/email-accounts", """
                {"accountName":"Sales Mail","emailAddress":"sales@example.invalid",
                 "senderName":"PCB Team","authType":"App password",
                 "smtpHost":"127.0.0.1","smtpPort":2525,"smtpSecurity":"STARTTLS",
                 "smtpUsername":"sales@example.invalid","smtpPassword":"%s",
                 "imapHost":"127.0.0.1","imapPort":1143,"imapSecurity":"SSL/TLS",
                 "imapUsername":"sales@example.invalid","imapPassword":"%s",
                 "dailyLimit":50,"enabled":true}
                """.formatted(SMTP_PASSWORD, IMAP_PASSWORD));
        assertThat(statusOf(created)).isEqualTo(201);
        String body = created.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(SMTP_PASSWORD).doesNotContain(IMAP_PASSWORD);
        JsonNode data = json(created).path("data");
        long accountId = data.path("account").path("id").asLong();
        assertThat(data.path("account").path("smtpStatus").asText()).isEqualTo("NOT_TESTED");
        assertThat(data.path("account").path("imapStatus").asText()).isEqualTo("NOT_TESTED");

        // 凭据库：两条密文记录，reference_key = account:{id}，明文不在库中任何列。
        Integer smtpRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM credential_vault WHERE owner_id = ? AND scope = 'smtp'"
                        + " AND reference_key = ?", Integer.class, ownerId, "account:" + accountId);
        Integer imapRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM credential_vault WHERE owner_id = ? AND scope = 'imap'"
                        + " AND reference_key = ?", Integer.class, ownerId, "account:" + accountId);
        assertThat(smtpRows).isEqualTo(1);
        assertThat(imapRows).isEqualTo(1);
        String ciphertext = jdbcTemplate.queryForObject(
                "SELECT ciphertext FROM credential_vault WHERE owner_id = ? AND scope = 'smtp'"
                        + " AND reference_key = ?", String.class, ownerId, "account:" + accountId);
        assertThat(ciphertext).isNotNull().doesNotContain(SMTP_PASSWORD);

        // 视图只回脱敏 hint（末 4 位），无口令。
        MvcResult view = getJson(token, "/api/v1/email-accounts/" + accountId);
        assertThat(json(view).path("data").path("credentialHint").asText()).isEqualTo("••••cdef");
        assertThat(view.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(SMTP_PASSWORD).doesNotContain(IMAP_PASSWORD);
    }

    @Test
    void smtpAndImapProbesAreDiagnosedSeparately() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Probe Mail");

        // 本地无监听端口：连接拒绝 → FAILED，逐协议给出可诊断消息。
        MvcResult result = postJson(token, "/api/v1/email-accounts/" + accountId + "/test",
                "{\"protocol\":\"both\"}");
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode results = json(result).path("data");
        assertThat(results.size()).isEqualTo(2);
        JsonNode smtp = findCheck(results, "smtp");
        JsonNode imap = findCheck(results, "imap");
        assertThat(smtp.path("status").asText()).isEqualTo("FAILED");
        assertThat(smtp.path("message").asText()).contains("SMTP");
        assertThat(imap.path("status").asText()).isEqualTo("FAILED");
        assertThat(imap.path("message").asText()).contains("IMAP");

        // 账号视图逐协议记录诊断结果。
        JsonNode view = json(getJson(token, "/api/v1/email-accounts/" + accountId)).path("data");
        assertThat(view.path("smtpStatus").asText()).isEqualTo("FAILED");
        assertThat(view.path("imapStatus").asText()).isEqualTo("FAILED");
        assertThat(view.path("smtpMessage").asText()).isNotBlank();
        assertThat(view.path("lastTestAt")).isNotNull();
    }

    @Test
    void testOnlyOneProtocolWhenRequested() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Single Probe");

        MvcResult result = postJson(token, "/api/v1/email-accounts/" + accountId + "/test",
                "{\"protocol\":\"smtp\"}");
        JsonNode results = json(result).path("data");
        assertThat(results.size()).isEqualTo(1);
        assertThat(results.get(0).path("protocol").asText()).isEqualTo("smtp");

        JsonNode view = json(getJson(token, "/api/v1/email-accounts/" + accountId)).path("data");
        assertThat(view.path("smtpStatus").asText()).isEqualTo("FAILED");
        // IMAP 未被测：保持 NOT_TESTED。
        assertThat(view.path("imapStatus").asText()).isEqualTo("NOT_TESTED");
    }

    @Test
    void disablingAccountPausesQueuedJobsAndRejectsDeleteWithQueuedJobs() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Pause Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);

        // 预置 CONNECTED，使批准后的发送能过预检。
        markConnected(accountId);
        MvcResult queued = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi","body":"Hello","approved":true,
                 "idempotencyKey":"key-pause-1"}
                """.formatted(accountId, companyId, contactId));
        assertThat(statusOf(queued)).isEqualTo(202);

        // 仍有 QUEUED 作业 → 删除被拒（409 STATE_CONFLICT）。
        MvcResult conflict = deleteAccount(token, accountId);
        assertThat(statusOf(conflict)).isEqualTo(409);
        assertThat(json(conflict).path("details").path("errorKey").asText())
                .isEqualTo("STATE_CONFLICT");

        // 禁用账号：QUEUED 作业全部置 PAUSED。
        MvcResult paused = putJson(token, "/api/v1/email-accounts/" + accountId + "/enabled",
                "{\"enabled\":false}");
        assertThat(statusOf(paused)).isEqualTo(200);
        assertThat(json(paused).path("data").path("pausedJobs").asInt()).isGreaterThan(0);

        // 清空作业行（FK RESTRICT：账号下存在任意作业行时删除被拒）后删除成功。
        jdbcTemplate.update("DELETE FROM email_send_jobs WHERE account_id = ? AND owner_id = ?",
                accountId, ownerIdOf(OWNER_A_EMAIL));
        MvcResult deleted = deleteAccount(token, accountId);
        assertThat(statusOf(deleted)).isEqualTo(200);
        assertThat(json(deleted).path("data").path("deleted").asBoolean()).isTrue();
    }

    // ---------------------------------------------------------------------
    // 模板：版本与渲染
    // ---------------------------------------------------------------------

    @Test
    void templateContentChangeAppendsImmutableVersion() throws Exception {
        String token = login(OWNER_A_EMAIL);

        MvcResult created = postJson(token, "/api/v1/email-templates", """
                {"templateName":"Outreach","category":"First Outreach","language":"zh-CN",
                 "subject":"Hi {{contact.name}}","body":"Hello {{company.name}}",
                 "enabled":true}
                """);
        assertThat(statusOf(created)).isEqualTo(201);
        long templateId = json(created).path("data").path("id").asLong();
        assertThat(json(created).path("data").path("version").asInt()).isEqualTo(1);

        long companyId = seedCompany();
        long contactId = seedContact(companyId);

        MvcResult updated = putJson(token, "/api/v1/email-templates/" + templateId, """
                {"templateName":"Outreach","category":"First Outreach","language":"zh-CN",
                 "subject":"Hi {{contact.name}}","body":"Hello {{company.name}}, our price is {{productPrice}}",
                 "enabled":true}
                """);
        assertThat(statusOf(updated)).isEqualTo(200);
        JsonNode data = json(updated).path("data");
        assertThat(data.path("version").asInt()).isEqualTo(2);
        assertThat(data.path("contentChanged").asBoolean()).isTrue();
        assertThat(data.path("changed").size()).isEqualTo(1);
        assertThat(data.path("changed").get(0).asText()).isEqualTo("body");

        // 版本账本：两行不可变记录（最新在前）。
        JsonNode history = json(getJson(token, "/api/v1/email-templates/" + templateId))
                .path("data").path("history");
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).path("version").asInt()).isEqualTo(2);
        assertThat(history.get(0).path("body").asText()).contains("{{productPrice}}");
        assertThat(history.get(0).path("event").asText()).isEqualTo("updated");
        assertThat(history.get(1).path("version").asInt()).isEqualTo(1);
        assertThat(history.get(1).path("event").asText()).isEqualTo("created");

        // 变量提取与渲染：missing 阻断、unknown 仅告警。
        MvcResult preview = postJson(token, "/api/v1/email-previews", """
                {"templateId":%d,"subject":"Hi {{contact.name}}",
                 "body":"Hello {{company.name}}, {{productName}} price is {{productPrice}}",
                 "companyId":%d,"contactId":%d,"accountId":0,
                 "productName":"HDI Board","to":"x@example.invalid"}
                """.formatted(templateId, companyId, contactId));
        assertThat(statusOf(preview)).isEqualTo(201);
        JsonNode previewData = json(preview).path("data");
        // 渲染取值来自库内真实数据（与受理/发信同一口径），不再是占位串。
        assertThat(previewData.path("subject").asText()).isEqualTo("Hi Test Contact");
        assertThat(previewData.path("body").asText()).contains("HDI Board");
        assertThat(previewData.path("body").asText()).contains("Test Company");
        assertThat(previewData.path("missing").size()).isEqualTo(1);
        assertThat(previewData.path("missing").get(0).asText()).isEqualTo("productPrice");
        assertThat(previewData.path("expiresAt")).isNotNull();
    }

    @Test
    void unknownVariableIsWarnNotBlock() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = seedCompany();
        long contactId = seedContact(companyId);
        MvcResult result = postJson(token, "/api/v1/email-previews", """
                {"companyId":%d,"contactId":%d,"accountId":0,
                 "subject":"Hi","body":"See {{typo.var}}","to":"x@example.invalid"}
                """.formatted(companyId, contactId));
        assertThat(statusOf(result)).isEqualTo(201);
        JsonNode data = json(result).path("data");
        assertThat(data.path("unknown").size()).isEqualTo(1);
        assertThat(data.path("unknown").get(0).asText()).isEqualTo("{{typo.var}}");
        assertThat(data.path("missing").size()).isEqualTo(0);
    }

    // ---------------------------------------------------------------------
    // 预检
    // ---------------------------------------------------------------------

    @Test
    void precheckReportsBlockingAccountWithoutSuccessfulSmtpTest() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Precheck Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);

        MvcResult result = postJson(token, "/api/v1/email-precheck", """
                {"accountId":%d,"subject":"Hi",
                 "body":"Hello","companyId":%d,"contactId":%d,"to":"x@example.invalid"}
                """.formatted(accountId, companyId, contactId));
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("blocking").size()).isGreaterThan(0);
        assertThat(data.path("checks")).isNotNull();
    }

    @Test
    void precheckPassesWhenEveryBlockingCheckIsGreen() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Green Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);
        markConnected(accountId);

        MvcResult result = postJson(token, "/api/v1/email-precheck", """
                {"accountId":%d,"subject":"Hi",
                 "body":"Hello","companyId":%d,"contactId":%d,"to":"x@example.invalid"}
                """.formatted(accountId, companyId, contactId));
        JsonNode data = json(result).path("data");
        assertThat(data.path("blocking").size()).isEqualTo(0);
    }

    // ---------------------------------------------------------------------
    // 审批：未批准/废弃/指纹不一致被拒绝
    // ---------------------------------------------------------------------

    @Test
    void sendWithoutApprovalIsRejectedWithFieldError() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "No Approval");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);

        MvcResult result = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi","body":"Hello","approved":false,
                 "idempotencyKey":"key-no-approval-1"}
                """.formatted(accountId, companyId, contactId));
        assertThat(statusOf(result)).isEqualTo(422);
        JsonNode fields = json(result).path("details").path("fieldErrors");
        assertThat(fields.size()).isGreaterThan(0);
        assertThat(fields.get(0).path("field").asText()).isEqualTo("approved");
    }

    @Test
    void contentChangeAfterPreviewInvalidatesApproval() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Stale Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);
        markConnected(accountId);

        // 预览并批准（approved=true）。
        MvcResult preview = postJson(token, "/api/v1/email-previews", """
                {"companyId":%d,"contactId":%d,"accountId":%d,
                 "subject":"Hi v1","body":"Hello v1","to":"x@example.invalid"}
                """.formatted(companyId, contactId, accountId));
        assertThat(statusOf(preview)).isEqualTo(201);
        long previewId = json(preview).path("data").path("previewId").asLong();

        MvcResult approved = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi v1","body":"Hello v1","approved":true,"previewId":%d,
                 "idempotencyKey":"key-stale-1"}
                """.formatted(accountId, companyId, contactId, previewId));
        assertThat(statusOf(approved)).isEqualTo(202);
        assertThat(json(approved).path("data").path("job").path("status").asText()).isEqualTo("QUEUED");

        // 改内容后沿用旧 previewId → 指纹不一致 → 409 STATE_CONFLICT。
        MvcResult stale = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi v2","body":"Hello v2","approved":true,"previewId":%d,
                 "idempotencyKey":"key-stale-2"}
                """.formatted(accountId, companyId, contactId, previewId));
        assertThat(statusOf(stale)).isEqualTo(409);
        assertThat(json(stale).path("details").path("errorKey").asText())
                .isEqualTo("STATE_CONFLICT");
    }

    @Test
    void expiredPreviewIsRejectedAsDiscardedApproval() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Expired Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);
        markConnected(accountId);

        MvcResult preview = postJson(token, "/api/v1/email-previews", """
                {"companyId":%d,"contactId":%d,"accountId":%d,
                 "subject":"Hi","body":"Hello","to":"x@example.invalid"}
                """.formatted(companyId, contactId, accountId));
        long previewId = json(preview).path("data").path("previewId").asLong();
        // 直接把 expires_at 拨到过去（模拟 15 分钟过期）。
        jdbcTemplate.update("UPDATE email_previews SET expires_at = now() - interval '1 minute'"
                + " WHERE id = ?", previewId);

        MvcResult result = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi","body":"Hello","approved":true,"previewId":%d,
                 "idempotencyKey":"key-expired-1"}
                """.formatted(accountId, companyId, contactId, previewId));
        assertThat(statusOf(result)).isEqualTo(409);
        assertThat(json(result).path("details").path("errorKey").asText())
                .isEqualTo("STATE_CONFLICT");
    }

    @Test
    void approvedSendIsQueuedAndIdempotentReplayReturnsSameJob() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Idempotent Mail");
        long companyId = seedCompany();
        long contactId = seedContact(companyId);
        markConnected(accountId);

        String body = """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"x@example.invalid",
                 "subject":"Hi","body":"Hello","approved":true,
                 "idempotencyKey":"key-idem-1"}
                """.formatted(accountId, companyId, contactId);
        MvcResult first = postJson(token, "/api/v1/emails/send", body);
        assertThat(statusOf(first)).isEqualTo(202);
        long jobId = json(first).path("data").path("job").path("id").asLong();
        assertThat(json(first).path("data").path("job").path("status").asText()).isEqualTo("QUEUED");
        assertThat(json(first).path("data").path("replayed").asBoolean()).isFalse();

        // 幂等重放：同键返回同一作业。
        MvcResult replay = postJson(token, "/api/v1/emails/send", body);
        assertThat(statusOf(replay)).isEqualTo(202);
        assertThat(json(replay).path("data").path("job").path("id").asLong()).isEqualTo(jobId);
        assertThat(json(replay).path("data").path("replayed").asBoolean()).isTrue();

        // 审批快照已落库（不可变：批准人 + 指纹 + 载荷）。
        Integer approvals = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_approvals WHERE owner_id = ? AND approver_id = ?",
                Integer.class, ownerIdOf(OWNER_A_EMAIL), ownerIdOf(OWNER_A_EMAIL));
        assertThat(approvals).isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // 跨 Owner
    // ---------------------------------------------------------------------

    @Test
    void crossOwnerAccessIsRejected() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        long accountId = createAccount(tokenA, "Owner A Mail");

        String tokenB = login(OWNER_B_EMAIL);
        MvcResult result = getJson(tokenB, "/api/v1/email-accounts/" + accountId);
        assertThat(statusOf(result)).isEqualTo(404);
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("NOT_FOUND");
    }

    // ---------------------------------------------------------------------
    // 辅助
    // ---------------------------------------------------------------------

    private long createAccount(String token, String name) throws Exception {
        MvcResult result = postJson(token, "/api/v1/email-accounts", """
                {"accountName":"%s","emailAddress":"%s@example.invalid",
                 "smtpHost":"127.0.0.1","smtpPort":2525,"smtpSecurity":"STARTTLS",
                 "smtpUsername":"%s@example.invalid","smtpPassword":"%s",
                 "imapHost":"127.0.0.1","imapPort":1143,"imapSecurity":"SSL/TLS",
                 "imapUsername":"%s@example.invalid","imapPassword":"%s",
                 "dailyLimit":50,"enabled":true}
                """.formatted(name, name.toLowerCase().replace(" ", "-"),
                        name.toLowerCase().replace(" ", "-"), SMTP_PASSWORD,
                        name.toLowerCase().replace(" ", "-"), IMAP_PASSWORD));
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("account").path("id").asLong();
    }

    private void markConnected(long accountId) {
        jdbcTemplate.update("UPDATE email_accounts SET smtp_status = 'CONNECTED',"
                + " smtp_message = 'test ok' WHERE id = ?", accountId);
    }

    private long nextCompanyId = 9001;
    private long nextContactId = 9101;

    private long seedCompany(long ownerId, long id) {
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, domain, state,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'Test Company', 'test.example.invalid', 'active', NULL,"
                + " 0, now(), now())", id, ownerId);
        return id;
    }

    private long seedCompany() throws Exception {
        return seedCompany(ownerIdOf(OWNER_A_EMAIL), nextCompanyId++);
    }

    private long seedContact(long companyId) throws Exception {
        return seedContact(ownerIdOf(OWNER_A_EMAIL), companyId, nextContactId++);
    }

    private long seedContact(long ownerId, long companyId, long id) {
        jdbcTemplate.update("INSERT INTO contacts (id, owner_id, company_id, full_name, email,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, 'Test Contact', 'contact@example.invalid', NULL,"
                + " 0, now(), now())", id, ownerId, companyId);
        return id;
    }

    private long ownerIdOf(String email) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private JsonNode findCheck(JsonNode checks, String protocol) {
        for (JsonNode check : checks) {
            if (protocol.equalsIgnoreCase(check.path("protocol").asText())) {
                return check;
            }
        }
        throw new AssertionError("no check for protocol " + protocol);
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

    private MvcResult getJson(String token, String path) throws Exception {
        return mockMvc.perform(get(path)
                        .header("Authorization", "Bearer " + token)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE))
                .andReturn();
    }

    private MvcResult postJson(String token, String path, String body) throws Exception {
        return mockMvc.perform(post(path)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content(body))
                .andReturn();
    }

    private MvcResult putJson(String token, String path, String body) throws Exception {
        return mockMvc.perform(put(path)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content(body))
                .andReturn();
    }

    private MvcResult deleteAccount(String token, long id) throws Exception {
        return mockMvc.perform(delete("/api/v1/email-accounts/" + id)
                        .header("Authorization", "Bearer " + token)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE))
                .andReturn();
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

    // ---------------------------------------------------------------------
    // J15：抑制名单端点（/suppressions）——F5 拦截证据
    // ---------------------------------------------------------------------

    @Test
    void suppressionCreateListAndRemoveRoundTrip() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long companyId = seedCompanyForSuppression(ownerId);
        long contactId = seedContact(ownerId, companyId, IdWorker.getId());

        // 创建：地址级 INVALID 抑制（INVALID 会同步联系人状态）
        MvcResult created = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"contact@example.invalid","reason":"INVALID","note":"test note"}
                """);
        assertThat(statusOf(created)).isEqualTo(200);
        JsonNode item = json(created).path("data");
        assertThat(item.path("type").asText()).isEqualTo("EMAIL");
        assertThat(item.path("value").asText()).isEqualTo("contact@example.invalid");
        assertThat(item.path("reason").asText()).isEqualTo("INVALID");
        long suppressionId = item.path("id").asLong();

        // 联系人状态同步为 INVALID（系统推导）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_status FROM contacts WHERE id = ?", String.class, contactId))
                .isEqualTo("INVALID");

        // 列表 + stats
        MvcResult listed = getJson(token, "/api/v1/suppressions?page=1&size=20");
        assertThat(statusOf(listed)).isEqualTo(200);
        JsonNode page = json(listed).path("data");
        assertThat(page.path("total").asLong()).isEqualTo(1L);
        assertThat(page.path("stats").path("invalid").asLong()).isEqualTo(1L);
        assertThat(page.path("records").get(0).path("contacts").get(0).path("fullName").asText())
                .isEqualTo("Test Contact");

        // 预检：收件人被抑制 → suppression check block（F5：提交后执行前复查；预检返回 200 + blocking）
        MvcResult precheck = postJson(token, "/api/v1/emails/precheck", """
                {"accountId":null,"templateId":null,"subject":"s","body":"b",
                 "companyId":%d,"contactId":"%d","to":"contact@example.invalid"}
                """.formatted(companyId, contactId));
        assertThat(statusOf(precheck)).isEqualTo(200);
        JsonNode data = json(precheck).path("data");
        boolean suppressed = false;
        for (JsonNode check : data.path("checks")) {
            if ("suppression".equals(check.path("key").asText())) {
                suppressed = "block".equals(check.path("state").asText());
            }
        }
        assertThat(suppressed).as("抑制命中必须 block").isTrue();

        // 移除：无 evidence → 400
        MvcResult badRemove = mockMvc.perform(delete("/api/v1/suppressions/" + suppressionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"evidence\":\"short\"}"))
                .andReturn();
        assertThat(statusOf(badRemove)).isEqualTo(400);

        // 移除：带 evidence → removed:true，联系人状态回落 UNVERIFIED
        MvcResult removed = mockMvc.perform(delete("/api/v1/suppressions/" + suppressionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"evidence\":\"verified with mailbox provider on 2026-12-10\"}"))
                .andReturn();
        assertThat(statusOf(removed)).isEqualTo(200);
        assertThat(json(removed).path("data").path("removed").asBoolean()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_status FROM contacts WHERE id = ?", String.class, contactId))
                .isEqualTo("UNVERIFIED");

        // 移除后预检不再 block
        MvcResult recheck = postJson(token, "/api/v1/emails/precheck", """
                {"accountId":null,"templateId":null,"subject":"s","body":"b",
                 "companyId":%d,"contactId":"%d","to":"contact@example.invalid"}
                """.formatted(companyId, contactId));
        JsonNode data2 = json(recheck).path("data");
        for (JsonNode check : data2.path("checks")) {
            if ("suppression".equals(check.path("key").asText())) {
                assertThat(check.path("state").asText()).isEqualTo("ok");
            }
        }
    }

    @Test
    void suppressionRejectsInvalidPayloadsAndDuplicate() throws Exception {
        String token = login(OWNER_A_EMAIL);

        // BOUNCED 不允许人工创建
        MvcResult bounced = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"x@example.invalid","reason":"BOUNCED"}
                """);
        assertThat(statusOf(bounced)).isEqualTo(400);

        // UNSUBSCRIBED 必须附 ≥3 字符备注
        MvcResult shortNote = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"y@example.invalid","reason":"UNSUBSCRIBED","note":"ab"}
                """);
        assertThat(statusOf(shortNote)).isEqualTo(400);

        // 非法邮箱
        MvcResult badEmail = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"not-an-email","reason":"MANUAL"}
                """);
        assertThat(statusOf(badEmail)).isEqualTo(400);

        // 创建成功后重复 → 409
        MvcResult first = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"z@example.invalid","reason":"MANUAL","note":"first"}
                """);
        assertThat(statusOf(first)).isEqualTo(200);
        MvcResult dup = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"z@example.invalid","reason":"MANUAL","note":"again"}
                """);
        assertThat(statusOf(dup)).isEqualTo(409);

        // UNSUBSCRIBED 移除必须 consentConfirmed
        MvcResult unsub = postJson(token, "/api/v1/suppressions", """
                {"type":"EMAIL","value":"u@example.invalid","reason":"UNSUBSCRIBED",
                 "note":"customer asked to stop"}
                """);
        assertThat(statusOf(unsub)).isEqualTo(200);
        long unsubId = json(unsub).path("data").path("id").asLong();
        MvcResult noConsent = mockMvc.perform(delete("/api/v1/suppressions/" + unsubId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"evidence\":\"long enough evidence text here\"}"))
                .andReturn();
        assertThat(statusOf(noConsent)).isEqualTo(422);
    }

    @Test
    void domainSuppressionBlocksEveryAddressAtThatDomain() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long companyId = seedCompanyForSuppression(ownerId);

        MvcResult created = postJson(token, "/api/v1/suppressions", """
                {"type":"DOMAIN","value":"Example.Invalid","reason":"MANUAL","note":"spam domain"}
                """);
        assertThat(statusOf(created)).isEqualTo(200);
        assertThat(json(created).path("data").path("value").asText())
                .isEqualTo("example.invalid");

        // 同域名任意地址：预检 block
        MvcResult precheck = postJson(token, "/api/v1/emails/precheck", """
                {"accountId":null,"templateId":null,"subject":"s","body":"b",
                 "companyId":%d,"contactId":null,"to":"someone@example.invalid"}
                """.formatted(companyId));
        assertThat(statusOf(precheck)).isEqualTo(200);
        JsonNode data = json(precheck).path("data");
        for (JsonNode check : data.path("checks")) {
            if ("suppression".equals(check.path("key").asText())) {
                assertThat(check.path("state").asText()).isEqualTo("block");
                assertThat(check.path("message").asText()).contains("MANUAL");
            }
        }

        // 其他域名不受影响
        MvcResult other = postJson(token, "/api/v1/emails/precheck", """
                {"accountId":null,"templateId":null,"subject":"s","body":"b",
                 "companyId":%d,"contactId":null,"to":"someone@example.com"}
                """.formatted(companyId));
        JsonNode data2 = json(other).path("data");
        for (JsonNode check : data2.path("checks")) {
            if ("suppression".equals(check.path("key").asText())) {
                assertThat(check.path("state").asText()).isEqualTo("ok");
            }
        }
    }

    private long seedCompanyForSuppression(long ownerId) {
        return seedCompany(ownerId, IdWorker.getId());
    }
}
