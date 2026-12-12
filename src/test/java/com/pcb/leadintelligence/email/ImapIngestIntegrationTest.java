package com.pcb.leadintelligence.email;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.email.imap.AccountCredentials;
import com.pcb.leadintelligence.email.imap.InboundEnvelope;
import com.pcb.leadintelligence.email.imap.MailboxClient;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J14 IMAP 收件同步证据（真实 PostgreSQL + 固定消息夹具 + 假 {@link MailboxClient}）。
 *
 * <p>覆盖完成标准「正常回复、自动回复、退信和歧义分别可解释，重复读取保持计数」：
 * <ul>
 *   <li>正常回复：In-Reply-To 命中 email_send_jobs.message_id → MATCHED/message-id，回填公司/联系人；</li>
 *   <li>自动回复：kind=AUTO_REPLY，不计入回复统计，只让 stats.system 增长；</li>
 *   <li>退信：kind=BOUNCE + 对 DSN Final-Recipient 写 BOUNCED 抑制；</li>
 *   <li>歧义：命中多个候选 → UNMATCHED/matched_by=ambiguous；</li>
 *   <li>退订：写 UNSUBSCRIBED 抑制并把消息标记 suppressed；</li>
 *   <li>重复读取同一批：只增加 duplicates，消息行数不变；</li>
 *   <li>游标推进：第二次 sync 的 fromUid 等于上次 last_uid。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(ImapIngestIntegrationTest.FakeMailboxConfig.class)
class ImapIngestIntegrationTest {

    private static final String DB_NAME = "pcb_j14_imap_" + System.nanoTime();

    private static final String OWNER_EMAIL = "imap-a@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String SMTP_PASSWORD = "smtp-secret-password-abcdef";

    /** 与发信侧一致：message_id 存带尖括号的稳定 Message-ID。 */
    private static final String SENT_MESSAGE_ID = "<sent-1@pcb-leadintelligence.invalid>";
    private static final String DUP_MESSAGE_ID = "<sent-dup@pcb-leadintelligence.invalid>";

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

    /** 固定消息夹具：替代真实 IMAP 连接，其余链路（分类/去重/关联/抑制/台账）全是真代码。 */
    @TestConfiguration
    static class FakeMailboxConfig {

        @Bean
        @Primary
        FakeMailboxClient fakeMailboxClient() {
            return new FakeMailboxClient();
        }
    }

    static class FakeMailboxClient implements MailboxClient {

        private final List<InboundEnvelope> envelopes = new ArrayList<>();
        private long uidValidity = 4711L;
        private long lastRequestedUid = -1;

        void reset() {
            envelopes.clear();
            uidValidity = 4711L;
            lastRequestedUid = -1;
        }

        void enqueue(InboundEnvelope envelope) {
            envelopes.add(envelope);
        }

        @Override
        public long getUidValidity(AccountCredentials credentials, String folder) {
            return uidValidity;
        }

        @Override
        public List<InboundEnvelope> fetchSince(AccountCredentials credentials, String folder,
                                                long lastUid) {
            lastRequestedUid = lastUid;
            return List.copyOf(envelopes);
        }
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

    @Autowired
    private MailboxClient mailboxClient;

    private FakeMailboxClient fake;

    private long nextCompanyId = 8101;
    private long nextContactId = 8201;

    @BeforeEach
    void resetState() {
        fake = (FakeMailboxClient) mailboxClient;
        fake.reset();
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        jdbcTemplate.execute("DELETE FROM email_sync_tasks");
        jdbcTemplate.execute("DELETE FROM email_imap_sync_state");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM email_approvals");
        jdbcTemplate.execute("DELETE FROM email_previews");
        jdbcTemplate.execute("DELETE FROM email_suppressions");
        jdbcTemplate.execute("DELETE FROM email_accounts");
        jdbcTemplate.execute("DELETE FROM contacts WHERE full_name = 'Test Contact'");
        jdbcTemplate.execute("DELETE FROM companies WHERE company_name = 'Test Company'");
        seedOwner(OWNER_EMAIL);
    }

    // ---------------------------------------------------------------------
    // 正常回复 / 自动回复 / 退信
    // ---------------------------------------------------------------------

    @Test
    void matchedReplyIsLinkedToSendJobByMessageId() throws Exception {
        String token = login(OWNER_EMAIL);
        long ownerId = ownerIdOf(OWNER_EMAIL);
        long accountId = createAccount(token, "Ingest Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);
        long jobId = enqueue(token, accountId, companyId, contactId, "key-j14-reply-1",
                "buyer@customer.invalid");
        jdbcTemplate.update("UPDATE email_send_jobs SET message_id = ?, status = 'ACCEPTED',"
                + " sent_at = now() WHERE id = ?", SENT_MESSAGE_ID, jobId);

        fake.enqueue(envelope(11, "<reply-1@customer.invalid>", SENT_MESSAGE_ID,
                "buyer@customer.invalid", "Re: PCB quote", "Please send the quotation.", null,
                null, false, "text/plain", null));

        MvcResult sync = postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}");
        assertThat(statusOf(sync))
                .withFailMessage("sync body: %s",
                        sync.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        JsonNode task = json(sync).path("data").get(0);
        assertThat(task.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(task.path("found").asInt()).isEqualTo(1);
        assertThat(task.path("new").asInt()).isEqualTo(1);
        assertThat(task.path("matched").asInt()).isEqualTo(1);
        assertThat(task.path("unmatched").asInt()).isZero();
        assertThat(task.path("auto").asInt()).isZero();
        assertThat(task.path("duplicates").asInt()).isZero();
        assertThat(task.path("fromUid").asLong()).isZero();

        JsonNode row = json(getJson(token, "/api/v1/emails")).path("data").path("records").get(0);
        assertThat(row.path("kind").asText()).isEqualTo("REPLY");
        assertThat(row.path("association").asText()).isEqualTo("MATCHED");
        assertThat(row.path("matchedBy").asText()).isEqualTo("message-id");
        assertThat(row.path("companyName").asText()).isEqualTo("Test Company");
        assertThat(row.path("contactName").asText()).isEqualTo("Test Contact");
        assertThat(row.path("inReplyTo").asText())
                .isEqualTo("sent-1@pcb-leadintelligence.invalid");

        Long matchedJob = jdbcTemplate.queryForObject(
                "SELECT matched_send_job_id FROM email_inbox_messages WHERE message_id = ?",
                Long.class, "reply-1@customer.invalid");
        assertThat(matchedJob).isEqualTo(jobId);
    }

    @Test
    void autoReplyIsClassifiedAndNeverCountedAsUnhandledReply() throws Exception {
        String token = login(OWNER_EMAIL);
        long ownerId = ownerIdOf(OWNER_EMAIL);
        long accountId = createAccount(token, "Auto Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);
        long jobId = enqueue(token, accountId, companyId, contactId, "key-j14-auto-1",
                "buyer@customer.invalid");
        jdbcTemplate.update("UPDATE email_send_jobs SET message_id = ?, status = 'ACCEPTED'"
                + " WHERE id = ?", SENT_MESSAGE_ID, jobId);

        fake.enqueue(envelope(12, "<auto-1@customer.invalid>", SENT_MESSAGE_ID,
                "buyer@customer.invalid", "Out of Office: Re: PCB quote",
                "I am out of the office until Monday.", "auto-replied", "text/plain", false,
                null, null));

        JsonNode task = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(task.path("auto").asInt()).isEqualTo(1);
        assertThat(task.path("matched").asInt()).isEqualTo(1);
        assertThat(task.path("unmatched").asInt()).isZero();

        JsonNode page = json(getJson(token, "/api/v1/emails?filter=ALL")).path("data");
        assertThat(page.path("stats").path("system").asLong()).isEqualTo(1);
        assertThat(page.path("stats").path("unhandled").asLong()).isZero();
        assertThat(page.path("records").get(0).path("kind").asText()).isEqualTo("AUTO_REPLY");
        // 自动回复不需要人工处理：UNHANDLED 过滤里不出现。
        assertThat(json(getJson(token, "/api/v1/emails?filter=UNHANDLED")).path("data")
                .path("total").asLong()).isZero();
    }

    @Test
    void bounceIsClassifiedAndCreatesBouncedSuppression() throws Exception {
        String token = login(OWNER_EMAIL);
        long ownerId = ownerIdOf(OWNER_EMAIL);
        long accountId = createAccount(token, "Bounce Mail");

        fake.enqueue(envelope(13, "<bounce-1@customer.invalid>", null,
                "mailer-daemon@customer.invalid", "Undelivered Mail Returned to Sender",
                "Delivery Status Notification", null,
                "multipart/report; report-type=delivery-status", true, "multipart/report",
                "bounced@customer.invalid"));

        JsonNode task = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(task.path("bounces").asInt()).isEqualTo(1);
        assertThat(task.path("matched").asInt()).isZero();

        JsonNode row = json(getJson(token, "/api/v1/emails?filter=SYSTEM")).path("data")
                .path("records").get(0);
        assertThat(row.path("kind").asText()).isEqualTo("BOUNCE");
        assertThat(row.path("association").asText()).isEqualTo("UNMATCHED");

        // 退信形成持久抑制证据：DSN Final-Recipient 作为被抑制地址。
        Integer bounced = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_suppressions WHERE owner_id = ? AND email = ?"
                        + " AND reason = 'BOUNCED' AND source = 'IMAP' AND removed_at IS NULL",
                Integer.class, ownerId, "bounced@customer.invalid");
        assertThat(bounced).isEqualTo(1);
        JsonNode suppressions = json(getJson(token, "/api/v1/suppressions?page=1&size=20"))
                .path("data");
        assertThat(suppressions.path("stats").path("bounced").asLong()).isEqualTo(1);
        assertThat(suppressions.path("records").get(0).path("source").asText()).isEqualTo("IMAP");
    }

    // ---------------------------------------------------------------------
    // 歧义 / 退订
    // ---------------------------------------------------------------------

    @Test
    void ambiguousCandidatesStayUnmatched() throws Exception {
        String token = login(OWNER_EMAIL);
        long ownerId = ownerIdOf(OWNER_EMAIL);
        long accountId = createAccount(token, "Ambiguous Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobA = enqueue(token, accountId, companyId, contactId, "key-j14-amb-1",
                "buyer@customer.invalid");
        long jobB = enqueue(token, accountId, companyId, contactId, "key-j14-amb-2",
                "buyer@customer.invalid");
        // 两个候选持有同一个 Message-ID（例如同键重试生成了两条作业）→ 无法判定归属。
        jdbcTemplate.update("UPDATE email_send_jobs SET message_id = ?, status = 'ACCEPTED'"
                + " WHERE id IN (?, ?)", DUP_MESSAGE_ID, jobA, jobB);

        fake.enqueue(envelope(14, "<reply-amb@customer.invalid>", DUP_MESSAGE_ID,
                "buyer@customer.invalid", "Re: PCB quote", "Which one is mine?", null, null,
                false, "text/plain", null));

        JsonNode task = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(task.path("matched").asInt()).isZero();
        assertThat(task.path("unmatched").asInt()).isEqualTo(1);

        JsonNode row = json(getJson(token, "/api/v1/emails")).path("data").path("records").get(0);
        assertThat(row.path("association").asText()).isEqualTo("UNMATCHED");
        assertThat(row.path("matchedBy").asText()).isEqualTo("ambiguous");
    }

    @Test
    void unsubscribeBodyCreatesSuppressionAndMarksMessage() throws Exception {
        String token = login(OWNER_EMAIL);
        long ownerId = ownerIdOf(OWNER_EMAIL);
        long accountId = createAccount(token, "Unsubscribe Mail");

        fake.enqueue(envelope(15, "<unsub-1@customer.invalid>", null, "buyer@customer.invalid",
                "Re: PCB quote", "Please unsubscribe me from your list.", null, null, false,
                "text/plain", null));

        JsonNode task = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(task.path("new").asInt()).isEqualTo(1);

        Integer unsubscribed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_suppressions WHERE owner_id = ? AND email = ?"
                        + " AND reason = 'UNSUBSCRIBED' AND source = 'IMAP' AND removed_at IS NULL"
                        + " AND note LIKE '%message_id=%'",
                Integer.class, ownerId, "buyer@customer.invalid");
        assertThat(unsubscribed).isEqualTo(1);

        // 记录 id 由雪花生成：先按列表拿真实 id 再取详情。
        long inboxId = json(getJson(token, "/api/v1/emails")).path("data").path("records")
                .get(0).path("id").asLong();
        JsonNode detail = json(getJson(token, "/api/v1/emails/" + inboxId)).path("data");
        assertThat(detail.path("suppressed").asBoolean()).isTrue();
        assertThat(detail.path("suppressedReason").asText()).isEqualTo("UNSUBSCRIBED");
    }

    // ---------------------------------------------------------------------
    // 幂等重读 / 游标推进
    // ---------------------------------------------------------------------

    @Test
    void resyncOnlyIncreasesDuplicatesAndAdvancesCursor() throws Exception {
        String token = login(OWNER_EMAIL);
        long accountId = createAccount(token, "Resync Mail");

        // 两个不同 UID 的消息；第二次同步仍返回同一批（模拟重复读取）。
        fake.enqueue(envelope(21, "<dup-1@customer.invalid>", null, "buyer@customer.invalid",
                "Re: PCB quote", "First reply.", null, null, false, "text/plain", null));
        fake.enqueue(envelope(22, "<dup-2@customer.invalid>", null, "robot@customer.invalid",
                "Automatic reply: PCB quote", "Away until Monday.", "auto-replied",
                "text/plain", false, null, null));

        JsonNode first = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(first.path("found").asInt()).isEqualTo(2);
        assertThat(first.path("new").asInt()).isEqualTo(2);
        assertThat(first.path("duplicates").asInt()).isZero();
        assertThat(first.path("fromUid").asLong()).isZero();
        assertThat(inboxRowCount()).isEqualTo(2);

        JsonNode second = json(postJson(token, "/api/v1/emails/sync",
                "{\"accountId\":" + accountId + "}")).path("data").get(0);
        assertThat(second.path("fromUid").asLong()).isEqualTo(22);
        assertThat(second.path("found").asInt()).isEqualTo(2);
        assertThat(second.path("new").asInt()).isZero();
        assertThat(second.path("duplicates").asInt()).isEqualTo(2);
        assertThat(inboxRowCount()).isEqualTo(2);
        assertThat(fake.lastRequestedUid).isEqualTo(22);

        // 台账可按 id 查询（前端轮询路径）。
        JsonNode fetched = json(getJson(token,
                "/api/v1/email-sync-tasks/" + second.path("id").asText())).path("data");
        assertThat(fetched.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(fetched.path("duplicates").asInt()).isEqualTo(2);
        assertThat(fetched.path("fromUid").asLong()).isEqualTo(22);
    }

    @Test
    void syncWithoutEnabledImapAccountReturnsEmptyList() throws Exception {
        String token = login(OWNER_EMAIL);
        JsonNode data = json(postJson(token, "/api/v1/emails/sync", "{}")).path("data");
        assertThat(data.isArray()).isTrue();
        assertThat(data.size()).isZero();

        // 跨 Owner 的账号 id → 404（不泄露资源存在性）。
        MvcResult missing = postJson(token, "/api/v1/emails/sync", "{\"accountId\":999999}");
        assertThat(statusOf(missing)).isEqualTo(404);
    }

    // ---------------------------------------------------------------------
    // 辅助
    // ---------------------------------------------------------------------

    private InboundEnvelope envelope(long uid, String messageId, String inReplyTo, String from,
                                     String subject, String body, String autoSubmitted,
                                     String contentType, boolean nullSender,
                                     String listUnsubscribe, String finalRecipient) {
        return new InboundEnvelope(uid, messageId, from, "Customer", "sales@example.invalid",
                subject, body, inReplyTo, null, autoSubmitted,
                contentType == null ? "text/plain" : contentType,
                OffsetDateTime.now(ZoneOffset.UTC), nullSender, listUnsubscribe, finalRecipient);
    }

    private long inboxRowCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_inbox_messages",
                Long.class);
    }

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
                name.toLowerCase().replace(" ", "-"), SMTP_PASSWORD));
        assertThat(statusOf(result))
                .withFailMessage("create account: %s",
                        result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(201);
        return json(result).path("data").path("account").path("id").asLong();
    }

    private void markConnected(long accountId) {
        jdbcTemplate.update("UPDATE email_accounts SET smtp_status = 'CONNECTED',"
                + " smtp_message = 'test ok' WHERE id = ?", accountId);
    }

    private long enqueue(String token, long accountId, long companyId, long contactId,
                         String idempotencyKey, String to) throws Exception {
        MvcResult result = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"%s",
                 "subject":"Hi","body":"Hello","approved":true,
                 "idempotencyKey":"%s"}
                """.formatted(accountId, companyId, contactId, to, idempotencyKey));
        assertThat(statusOf(result))
                .withFailMessage("enqueue: %s",
                        result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(202);
        return json(result).path("data").path("job").path("id").asLong();
    }

    private long seedCompany(long ownerId) {
        long id = nextCompanyId++;
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, domain, state,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'Test Company', NULL, 'active', NULL, 0, now(), now())",
                id, ownerId);
        return id;
    }

    private long seedContact(long ownerId, long companyId) {
        long id = nextContactId++;
        jdbcTemplate.update("INSERT INTO contacts (id, owner_id, company_id, full_name, email,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, 'Test Contact', ?, NULL, 0, now(), now())",
                id, ownerId, companyId, "contact-" + id + "@example.invalid");
        return id;
    }

    private long ownerIdOf(String email) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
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
