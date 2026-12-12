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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J14 收件箱端点证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖：
 * <ul>
 *   <li>列表分页与五档 filter（ALL/UNHANDLED/UNMATCHED/UNREAD/SYSTEM）、keywords 与 stats；</li>
 *   <li>详情线程（同引用链/同公司）、公司与联系人摘要；</li>
 *   <li>已读（幂等）；已处理与重开；重复标记已处理 → 409 STATE_CONFLICT；</li>
 *   <li>人工关联（association=MANUAL、matched_by=manual；跨 Owner 公司 → 404）；</li>
 *   <li>未认证 401；跨 Owner 详情 404。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class InboxEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j14_inbox_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "inbox-a@example.invalid";
    private static final String OWNER_B_EMAIL = "inbox-b@example.invalid";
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

    private long nextMessageId = 7001;
    private long nextUid = 501;

    @BeforeEach
    void resetState() {
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        jdbcTemplate.execute("DELETE FROM email_sync_tasks");
        jdbcTemplate.execute("DELETE FROM email_imap_sync_state");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM email_suppressions");
        jdbcTemplate.execute("DELETE FROM email_accounts");
        jdbcTemplate.execute("DELETE FROM contacts WHERE full_name = 'Test Contact'");
        jdbcTemplate.execute("DELETE FROM companies WHERE company_name = 'Test Company'");
        // Owner 必须在清理之后重建（同一 @BeforeEach 内保证顺序）。
        seedOwner(OWNER_A_EMAIL);
        seedOwner(OWNER_B_EMAIL);
    }

    // ---------------------------------------------------------------------
    // 列表 / 统计
    // ---------------------------------------------------------------------

    @Test
    void listAppliesFiveFiltersAndStats() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerId, "Inbox Mail");

        long replyUnmatched = seedMessage(ownerId, accountId, "m-reply-1", "buyer@customer.invalid",
                "Re: PCB quote", "REPLY", "UNMATCHED", "UNHANDLED", false, null, null);
        seedMessage(ownerId, accountId, "m-reply-2", "buyer2@customer.invalid",
                "Re: PCB quote 2", "REPLY", "MATCHED", "UNHANDLED", true, null, null);
        seedMessage(ownerId, accountId, "m-auto-1", "robot@customer.invalid",
                "Out of Office: Re: PCB quote", "AUTO_REPLY", "UNMATCHED", "UNHANDLED", false,
                null, null);
        seedMessage(ownerId, accountId, "m-bounce-1", "mailer-daemon@customer.invalid",
                "Undelivered Mail Returned to Sender", "BOUNCE", "UNMATCHED", "UNHANDLED", true,
                null, null);

        // 全部：4 条，stats 按五档口径统计（未处理只算 REPLY）。
        JsonNode all = json(getJson(token, "/api/v1/emails?page=1&size=20&filter=ALL")).path("data");
        assertThat(all.path("total").asLong()).isEqualTo(4);
        assertThat(all.path("stats").path("all").asLong()).isEqualTo(4);
        assertThat(all.path("stats").path("unread").asLong()).isEqualTo(2);
        assertThat(all.path("stats").path("unhandled").asLong()).isEqualTo(2);
        assertThat(all.path("stats").path("unmatched").asLong()).isEqualTo(3);
        assertThat(all.path("stats").path("system").asLong()).isEqualTo(2);

        assertThat(filterTotal(token, "UNHANDLED")).isEqualTo(2);
        assertThat(filterTotal(token, "UNMATCHED")).isEqualTo(3);
        assertThat(filterTotal(token, "UNREAD")).isEqualTo(2);
        assertThat(filterTotal(token, "SYSTEM")).isEqualTo(2);

        // 分页：size=2 的第二页仍是 2 条，total 保持 4。
        JsonNode page2 = json(getJson(token, "/api/v1/emails?page=2&size=2&filter=ALL")).path("data");
        assertThat(page2.path("records").size()).isEqualTo(2);
        assertThat(page2.path("total").asLong()).isEqualTo(4);
        assertThat(page2.path("page").asInt()).isEqualTo(2);

        // 关键词命中发件人；命中不了的主题返回空。
        assertThat(filterTotal(token, "ALL", "&keyword=buyer@customer")).isEqualTo(1);
        assertThat(filterTotal(token, "ALL", "&keyword=no-such-keyword")).isZero();

        // 行字段契约：id 为字符串、at 为毫秒、isRead/handled/kind/association 可读。
        JsonNode row = findRecord(all.path("records"), replyUnmatched);
        assertThat(row.path("id").asText()).isEqualTo(String.valueOf(replyUnmatched));
        assertThat(row.path("fromEmail").asText()).isEqualTo("buyer@customer.invalid");
        assertThat(row.path("kind").asText()).isEqualTo("REPLY");
        assertThat(row.path("association").asText()).isEqualTo("UNMATCHED");
        assertThat(row.path("isRead").asBoolean()).isFalse();
        assertThat(row.path("handled").asBoolean()).isFalse();
        assertThat(row.path("at").asLong()).isGreaterThan(0);
        assertThat(row.path("accountName").asText()).isEqualTo("Inbox Mail");
    }

    @Test
    void unknownFilterIsRejected() throws Exception {
        String token = login(OWNER_A_EMAIL);
        MvcResult result = getJson(token, "/api/v1/emails?filter=BOGUS");
        assertThat(statusOf(result)).isEqualTo(422);
        assertThat(json(result).path("details").path("errorKey").asText())
                .isEqualTo("UNSUPPORTED_FILTER");
    }

    // ---------------------------------------------------------------------
    // 详情 / 线程
    // ---------------------------------------------------------------------

    @Test
    void detailReturnsThreadAndLinkedCompanyAndContact() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerId, "Detail Mail");
        long companyId = seedCompany(ownerId, IdWorker.getId());
        long contactId = seedContact(ownerId, companyId, IdWorker.getId());

        long reply = seedMessage(ownerId, accountId, "m-detail-1", "buyer@customer.invalid",
                "Re: PCB quote", "REPLY", "MATCHED", "UNHANDLED", true, companyId, contactId);
        long followUp = seedMessage(ownerId, accountId, "m-detail-2", "buyer@customer.invalid",
                "Re: PCB quote (updated)", "REPLY", "MATCHED", "UNHANDLED", true, companyId,
                contactId);
        jdbcTemplate.update("UPDATE email_inbox_messages SET in_reply_to = ? WHERE id = ?",
                "m-detail-2", reply);

        MvcResult result = getJson(token, "/api/v1/emails/" + reply);
        assertThat(statusOf(result)).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("messageId").asText()).isEqualTo("m-detail-1");
        assertThat(data.path("body").asText()).contains("test body");
        assertThat(data.path("company").path("companyName").asText()).isEqualTo("Test Company");
        assertThat(data.path("company").path("archived").asBoolean()).isFalse();
        assertThat(data.path("contact").path("fullName").asText()).isEqualTo("Test Contact");
        assertThat(data.has("analysis")).isTrue();
        assertThat(data.path("analysis").isNull()).isTrue();

        JsonNode thread = data.path("thread");
        assertThat(thread.size()).isEqualTo(1);
        assertThat(thread.get(0).path("id").asLong()).isEqualTo(followUp);
        assertThat(thread.get(0).path("direction").asText()).isEqualTo("INBOUND");
        assertThat(thread.get(0).path("at").asLong()).isGreaterThan(0);
    }

    // ---------------------------------------------------------------------
    // 已读 / 已处理
    // ---------------------------------------------------------------------

    @Test
    void markReadIsIdempotent() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerId, "Read Mail");
        long messageId = seedMessage(ownerId, accountId, "m-read-1", "buyer@customer.invalid",
                "Re: hello", "REPLY", "MATCHED", "UNHANDLED", false, null, null);

        MvcResult first = postJson(token, "/api/v1/emails/" + messageId + "/read", "{}");
        assertThat(statusOf(first)).isEqualTo(200);
        assertThat(json(first).path("data").path("id").asLong()).isEqualTo(messageId);
        assertThat(json(first).path("data").path("read").asBoolean()).isTrue();

        OffsetDateTime firstReadAt = jdbcTemplate.queryForObject(
                "SELECT read_at FROM email_inbox_messages WHERE id = ?", OffsetDateTime.class,
                messageId);
        assertThat(firstReadAt).isNotNull();

        // 幂等：重复标记不改变首次已读时间。
        assertThat(statusOf(postJson(token, "/api/v1/emails/" + messageId + "/read", "{}")))
                .isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT read_at FROM email_inbox_messages WHERE id = ?", OffsetDateTime.class,
                messageId)).isEqualTo(firstReadAt);
    }

    @Test
    void markHandledRejectsDuplicateAndSupportsReopen() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerId, "Handled Mail");
        long messageId = seedMessage(ownerId, accountId, "m-handled-1", "buyer@customer.invalid",
                "Re: quote", "REPLY", "MATCHED", "UNHANDLED", false, null, null);

        MvcResult handled = postJson(token, "/api/v1/emails/" + messageId + "/mark-handled",
                "{\"handled\":true,\"note\":\"called back\"}");
        assertThat(statusOf(handled)).isEqualTo(200);
        JsonNode data = json(handled).path("data");
        assertThat(data.path("handled").asBoolean()).isTrue();
        assertThat(data.path("handledNote").asText()).isEqualTo("called back");
        assertThat(data.path("handledAt").asText()).isNotBlank();
        // 处理即已读。
        assertThat(data.path("isRead").asBoolean()).isTrue();

        // 重复标记 → 409 STATE_CONFLICT（不覆盖首次处理时间与备注）。
        MvcResult duplicate = postJson(token, "/api/v1/emails/" + messageId + "/mark-handled",
                "{\"handled\":true,\"note\":\"again\"}");
        assertThat(statusOf(duplicate)).isEqualTo(409);
        assertThat(json(duplicate).path("details").path("errorKey").asText())
                .isEqualTo("STATE_CONFLICT");

        // 重开：handled=false 清空处理痕迹。
        MvcResult reopened = postJson(token, "/api/v1/emails/" + messageId + "/mark-handled",
                "{\"handled\":false}");
        assertThat(statusOf(reopened)).isEqualTo(200);
        JsonNode reopenedData = json(reopened).path("data");
        assertThat(reopenedData.path("handled").asBoolean()).isFalse();
        assertThat(reopenedData.has("handledAt")).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM email_inbox_messages WHERE id = ?", String.class, messageId))
                .isEqualTo("UNHANDLED");
    }

    // ---------------------------------------------------------------------
    // 人工关联
    // ---------------------------------------------------------------------

    @Test
    void resolveAssociationLinksOwnCompanyAndRejectsCrossOwner() throws Exception {
        String tokenA = login(OWNER_A_EMAIL);
        long ownerIdA = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerIdA, "Resolve Mail");
        long companyId = seedCompany(ownerIdA, IdWorker.getId());
        long contactId = seedContact(ownerIdA, companyId, IdWorker.getId());
        long messageId = seedMessage(ownerIdA, accountId, "m-resolve-1", "buyer@customer.invalid",
                "问一下 PCB 报价", "REPLY", "UNMATCHED", "UNHANDLED", true, null, null);

        // 跨 Owner 的公司 → 404（不泄露资源存在性）。
        long ownerIdB = ownerIdOf(OWNER_B_EMAIL);
        long foreignCompany = seedCompany(ownerIdB, IdWorker.getId());
        MvcResult crossOwner = postJson(tokenA,
                "/api/v1/emails/" + messageId + "/resolve-association",
                "{\"companyId\":%d,\"note\":\"looks like the same buyer\"}".formatted(foreignCompany));
        assertThat(statusOf(crossOwner)).isEqualTo(404);

        // 缺 companyId → 422 VALIDATION_FAILED。
        MvcResult missing = postJson(tokenA,
                "/api/v1/emails/" + messageId + "/resolve-association", "{\"note\":\"x\"}");
        assertThat(statusOf(missing)).isEqualTo(422);
        assertThat(json(missing).path("details").path("errorKey").asText())
                .isEqualTo("VALIDATION_FAILED");

        // 正常关联：MANUAL + manual，回填公司与联系人，且不自动置为已处理。
        MvcResult resolved = postJson(tokenA,
                "/api/v1/emails/" + messageId + "/resolve-association",
                "{\"companyId\":%d,\"contactId\":\"%d\",\"note\":\"buyer signed from this domain\"}"
                        .formatted(companyId, contactId));
        assertThat(statusOf(resolved)).isEqualTo(200);
        JsonNode data = json(resolved).path("data");
        assertThat(data.path("association").asText()).isEqualTo("MANUAL");
        assertThat(data.path("matchedBy").asText()).isEqualTo("manual");
        assertThat(data.path("companyId").asLong()).isEqualTo(companyId);
        assertThat(data.path("companyName").asText()).isEqualTo("Test Company");
        assertThat(data.path("contactId").asText()).isEqualTo(String.valueOf(contactId));
        assertThat(data.path("contactName").asText()).isEqualTo("Test Contact");
        assertThat(data.path("handled").asBoolean()).isFalse();

        // 联系人属于另一公司 → 404。
        long otherCompany = seedCompany(ownerIdA, IdWorker.getId());
        MvcResult wrongContact = postJson(tokenA,
                "/api/v1/emails/" + messageId + "/resolve-association",
                "{\"companyId\":%d,\"contactId\":\"%d\",\"note\":\"mismatch\"}"
                        .formatted(otherCompany, contactId));
        assertThat(statusOf(wrongContact)).isEqualTo(404);
    }

    // ---------------------------------------------------------------------
    // 鉴权 / 越权
    // ---------------------------------------------------------------------

    @Test
    void unauthenticatedAndCrossOwnerRequestsAreRejected() throws Exception {
        MvcResult anonymous = mockMvc.perform(get("/api/v1/emails")).andReturn();
        assertThat(statusOf(anonymous)).isEqualTo(401);

        String tokenA = login(OWNER_A_EMAIL);
        long ownerIdA = ownerIdOf(OWNER_A_EMAIL);
        long accountId = seedAccount(ownerIdA, "Owner A Mail");
        long messageId = seedMessage(ownerIdA, accountId, "m-owner-1", "buyer@customer.invalid",
                "Re: hi", "REPLY", "MATCHED", "UNHANDLED", false, null, null);

        String tokenB = login(OWNER_B_EMAIL);
        MvcResult detail = getJson(tokenB, "/api/v1/emails/" + messageId);
        assertThat(statusOf(detail)).isEqualTo(404);
        assertThat(json(detail).path("details").path("errorKey").asText()).isEqualTo("NOT_FOUND");

        MvcResult markHandled = postJson(tokenB,
                "/api/v1/emails/" + messageId + "/mark-handled", "{}");
        assertThat(statusOf(markHandled)).isEqualTo(404);

        // 列表也按 Owner 隔离：B 看不到 A 的消息。
        assertThat(json(getJson(tokenB, "/api/v1/emails")).path("data").path("total").asLong())
                .isZero();
        assertThat(json(getJson(tokenA, "/api/v1/emails")).path("data").path("total").asLong())
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // 辅助
    // ---------------------------------------------------------------------

    private long filterTotal(String token, String filter) throws Exception {
        return filterTotal(token, filter, "");
    }

    private long filterTotal(String token, String filter, String extra) throws Exception {
        MvcResult result = getJson(token, "/api/v1/emails?filter=" + filter + extra);
        assertThat(statusOf(result))
                .withFailMessage("filter %s: %s", filter,
                        result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        return json(result).path("data").path("total").asLong();
    }

    private JsonNode findRecord(JsonNode records, long id) {
        for (JsonNode record : records) {
            if (record.path("id").asLong() == id) {
                return record;
            }
        }
        throw new AssertionError("record not found: " + id);
    }

    private long seedAccount(long ownerId, String name) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_accounts (id, owner_id, account_name, email_address,"
                + " smtp_host, imap_host) VALUES (?, ?, ?, ?, '127.0.0.1', '127.0.0.1')",
                id, ownerId, name, name.toLowerCase().replace(" ", "-") + "@example.invalid");
        return id;
    }

    private long seedMessage(long ownerId, long accountId, String messageId, String from,
                             String subject, String kind, String association, String status,
                             boolean read, Long companyId, Long contactId) {
        long id = nextMessageId++;
        long uid = nextUid++;
        jdbcTemplate.update("INSERT INTO email_inbox_messages"
                        + " (id, owner_id, account_id, uid, uid_validity, message_id, from_email,"
                        + " to_email, subject, body, preview, direction, kind, association,"
                        + " matched_by, status, received_at, read_at, company_id, contact_id)"
                        + " VALUES (?, ?, ?, ?, 900, ?, ?, 'sales@example.invalid', ?, ?, ?,"
                        + " 'INBOUND', ?, ?, 'none', ?, now(), ?, ?, ?)",
                id, ownerId, accountId, uid, messageId, from, subject, "test body for " + subject,
                "test body for " + subject, kind, association, status,
                read ? OffsetDateTime.now(ZoneOffset.UTC) : null, companyId, contactId);
        return id;
    }

    private long seedCompany(long ownerId, long id) {
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, domain, state,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'Test Company', NULL, 'active', NULL, 0, now(), now())",
                id, ownerId);
        return id;
    }

    private long seedContact(long ownerId, long companyId, long id) {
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
