package com.pcb.leadintelligence.sales;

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

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J22 商机 / RFQ / 报价集成证据（真实 PostgreSQL）。
 *
 * <p>覆盖 F9 完成标准：
 * <ul>
 *   <li>商机：阶段迁移规则（输单/赢单/重开必须满足前置条件）、乐观锁 409、按币种分组且未知估值不按 0；</li>
 *   <li>RFQ：Inbox 预填 → 建单（自动建商机、邮件标记已处理）→ <b>同一封邮件重复建单 409</b>；
 *       非法状态迁移 409；</li>
 *   <li>报价：单价 × 数量总额、草稿版本冲突 409、只有草稿可编辑、SENT 复用同客户发信任务、
 *       发出后 RFQ→QUOTED 与商机→QUOTATION_SENT、接受后返回赢单建议、过期由 valid_until 派生、
 *       {@code quotation_versions} 历史可追溯。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SalesFlowIntegrationTest {

    private static final String DB_NAME = "pcb_j22_sales_" + System.nanoTime();
    private static final String OWNER_EMAIL = "sales-j22@example.invalid";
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

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("DELETE FROM quotation_versions");
        jdbcTemplate.execute("DELETE FROM sales_events");
        jdbcTemplate.execute("DELETE FROM quotations");
        jdbcTemplate.execute("DELETE FROM rfqs");
        jdbcTemplate.execute("DELETE FROM opportunities");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM contacts");
        jdbcTemplate.execute("DELETE FROM company_sources");
        jdbcTemplate.execute("DELETE FROM companies");
        authSessionMapper.delete(null);
        accountMapper.delete(null);

        long ownerId = IdWorker.getId();
        OwnerAccount account = new OwnerAccount();
        account.setId(ownerId);
        account.setOwnerId(ownerId);
        account.setEmail(OWNER_EMAIL);
        account.setNormalizedEmail(OWNER_EMAIL);
        account.setDisplayName("sales-j22");
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
    }

    // ------------------------------------------------------------------ 商机

    @Test
    void opportunityStagesVersionAndCurrencyRollup() throws Exception {
        String token = login();
        long companyId = createCompany(token, "J22 Opportunity Co");

        MvcResult created = postJson(token, "/api/v1/opportunities",
                "{\"companyId\":\"" + companyId + "\",\"name\":\"6-layer control board\","
                        + "\"value\":12000.50,\"currency\":\"USD\","
                        + "\"expectedCloseDate\":\"" + LocalDate.now().plusDays(30) + "\"}");
        assertThat(statusOf(created)).isEqualTo(201);
        JsonNode opp = json(created).path("data");
        String code = opp.path("id").asText();
        assertThat(code).startsWith("OPP-");
        assertThat(opp.path("stage").asText()).isEqualTo("NEW_LEAD");
        assertThat(opp.path("version").asLong()).isEqualTo(1L);
        assertThat(opp.path("companyId").asText()).isEqualTo(String.valueOf(companyId));

        // 新建只能落在未结束阶段
        MvcResult closedAtBirth = postJson(token, "/api/v1/opportunities",
                "{\"companyId\":\"" + companyId + "\",\"name\":\"Born won\",\"stage\":\"WON\"}");
        assertThat(statusOf(closedAtBirth)).isEqualTo(422);
        assertThat(json(closedAtBirth).path("details").path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("stage");

        // 输单必须给原因
        MvcResult lostWithoutReason = putJson(token, "/api/v1/opportunities/" + code,
                "{\"version\":1,\"name\":\"6-layer control board\",\"value\":12000.50,"
                        + "\"currency\":\"USD\",\"stage\":\"LOST\"}");
        assertThat(statusOf(lostWithoutReason)).isEqualTo(422);

        // 赢单前必须有估值：先把估值清空再尝试 WON
        MvcResult cleared = putJson(token, "/api/v1/opportunities/" + code,
                "{\"version\":1,\"name\":\"6-layer control board\",\"value\":null,"
                        + "\"currency\":\"USD\",\"stage\":\"QUALIFIED\"}");
        assertThat(statusOf(cleared)).isEqualTo(200);
        assertThat(json(cleared).path("data").path("version").asLong()).isEqualTo(2L);

        MvcResult wonWithoutValue = putJson(token, "/api/v1/opportunities/" + code,
                "{\"version\":2,\"name\":\"6-layer control board\",\"value\":null,"
                        + "\"currency\":\"USD\",\"stage\":\"WON\"}");
        assertThat(statusOf(wonWithoutValue)).isEqualTo(422);
        assertThat(json(wonWithoutValue).path("details").path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("value");

        // 版本冲突：用旧版本再写一次 → 409 STALE_VERSION
        MvcResult stale = putJson(token, "/api/v1/opportunities/" + code,
                "{\"version\":1,\"name\":\"Renamed\",\"value\":15000,\"currency\":\"USD\","
                        + "\"stage\":\"QUALIFIED\"}");
        assertThat(statusOf(stale)).isEqualTo(409);
        assertThat(json(stale).path("details").path("errorKey").asText()).isEqualTo("STALE_VERSION");

        // 第二个商机用 EUR，验证币种绝不合并
        postJson(token, "/api/v1/opportunities",
                "{\"companyId\":\"" + companyId + "\",\"name\":\"EUR sample order\","
                        + "\"value\":9000,\"currency\":\"EUR\",\"stage\":\"QUOTATION_SENT\"}");

        JsonNode page = json(getJson(token, "/api/v1/opportunities?size=100")).path("data");
        assertThat(page.path("total").asLong()).isEqualTo(2L);
        JsonNode qualified = null;
        for (JsonNode stat : page.path("stats")) {
            if ("QUALIFIED".equals(stat.path("stage").asText())) {
                qualified = stat;
            }
        }
        assertThat(qualified).isNotNull();
        assertThat(qualified.path("unvalued").asLong()).isEqualTo(1L);
        assertThat(page.path("pipelineByCurrency").has("EUR")).isTrue();
        JsonNode quotationSent = page.path("stats").get(5);
        assertThat(quotationSent.path("stage").asText()).isEqualTo("QUOTATION_SENT");
        assertThat(quotationSent.path("valueByCurrency").path("EUR").decimalValue())
                .isEqualByComparingTo("9000");

        JsonNode detail = json(getJson(token, "/api/v1/opportunities/" + code)).path("data");
        assertThat(detail.path("history").isArray()).isTrue();
        assertThat(detail.path("history").size()).isGreaterThanOrEqualTo(2);
        assertThat(detail.path("rfqList").isArray()).isTrue();
        assertThat(detail.path("quoteList").isArray()).isTrue();
    }

    // ------------------------------------------------------------------ RFQ

    @Test
    void inboxPrefillRfqDedupeAndIllegalTransition() throws Exception {
        String token = login();
        long companyId = createCompany(token, "J22 RFQ Co");
        long ownerId = ownerIdOf();
        long emailId = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_inbox_messages (id, owner_id, message_id, from_email, subject,"
                        + " received_at, direction, company_id, body) VALUES (?, ?, ?, ?, ?, now(), 'INBOUND', ?, ?)",
                emailId, ownerId, "j22-inbound-1", "buyer@rfq.example",
                "RFQ: 4-layer 1000 pcs", companyId,
                "Hi, please quote 1000 pcs 4-layer FR4 1.6mm ENIG, board size 100x80mm, min trace 0.15/0.15mm,"
                        + " delivery by " + LocalDate.now().plusDays(21) + ".");

        JsonNode prefill = json(getJson(token, "/api/v1/rfqs/prefill?fromEmail=" + emailId)).path("data");
        assertThat(prefill.path("companyId").asText()).isEqualTo(String.valueOf(companyId));
        assertThat(prefill.path("rfqDetected").asBoolean()).isTrue();
        assertThat(prefill.path("quantity").asInt()).isEqualTo(1000);
        assertThat(prefill.path("spec").path("layers").asInt()).isEqualTo(4);
        assertThat(prefill.path("spec").path("material").asText()).isEqualTo("FR4");
        assertThat(prefill.path("spec").path("finish").asText()).isEqualTo("ENIG");
        // 全局 Jackson 丢弃 null，字段缺失即「尚未建过 RFQ」
        assertThat(prefill.path("existing").isMissingNode() || prefill.path("existing").isNull()).isTrue();

        MvcResult created = postJson(token, "/api/v1/rfqs",
                "{\"companyId\":\"" + companyId + "\",\"product\":\"PCB\","
                        + "\"quantity\":1000,\"sourceEmailId\":" + emailId + ","
                        + "\"spec\":{\"layers\":4,\"material\":\"FR4\",\"thickness\":\"1.6mm\","
                        + "\"finish\":\"ENIG\",\"size\":\"100x80mm\"},\"note\":\"From inbox\"}");
        assertThat(statusOf(created)).isEqualTo(201);
        JsonNode rfq = json(created).path("data");
        String rfqCode = rfq.path("id").asText();
        assertThat(rfqCode).startsWith("RFQ-");
        assertThat(rfq.path("opportunityId").asText()).startsWith("OPP-");
        assertThat(rfq.path("status").asText()).isEqualTo("NEW");
        assertThat(rfq.path("specText").asText()).contains("4L").contains("FR4");

        // 邮件被标记为已处理
        Integer handled = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_inbox_messages WHERE id = ? AND handled_at IS NOT NULL"
                        + " AND status = 'HANDLED'", Integer.class, emailId);
        assertThat(handled).isEqualTo(1);

        // 同一封邮件再建一次 → 409，并给出已存在的 RFQ 编号
        MvcResult duplicate = postJson(token, "/api/v1/rfqs",
                "{\"companyId\":\"" + companyId + "\",\"product\":\"PCB\",\"quantity\":10,"
                        + "\"sourceEmailId\":" + emailId + "}");
        assertThat(statusOf(duplicate)).isEqualTo(409);
        assertThat(json(duplicate).path("details").path("errorKey").asText()).isEqualTo("STATE_CONFLICT");
        assertThat(json(duplicate).path("details").path("existingRfqId").asText()).isEqualTo(rfqCode);
        JsonNode prefillAgain = json(getJson(token, "/api/v1/rfqs/prefill?fromEmail=" + emailId)).path("data");
        assertThat(prefillAgain.path("existing").asText()).isEqualTo(rfqCode);

        // 非法迁移：先关闭（LOST），再从终态回到 REVIEWING → 409
        MvcResult closed = putJson(token, "/api/v1/rfqs/" + rfqCode,
                "{\"version\":1,\"status\":\"LOST\",\"reason\":\"Customer cancelled the project\"}");
        assertThat(statusOf(closed)).isEqualTo(200);
        assertThat(json(closed).path("data").path("status").asText()).isEqualTo("LOST");

        MvcResult illegal = putJson(token, "/api/v1/rfqs/" + rfqCode,
                "{\"version\":2,\"status\":\"REVIEWING\"}");
        assertThat(statusOf(illegal)).isEqualTo(409);
        assertThat(json(illegal).path("details").path("errorKey").asText()).isEqualTo("STATE_CONFLICT");

        // 关闭后内容只读
        MvcResult readOnly = putJson(token, "/api/v1/rfqs/" + rfqCode,
                "{\"version\":2,\"product\":\"PCBA\",\"quantity\":5}");
        assertThat(statusOf(readOnly)).isEqualTo(409);
    }

    // ------------------------------------------------------------------ 报价

    @Test
    void quotationVersionsSendChainAndCurrencyGroups() throws Exception {
        String token = login();
        long companyId = createCompany(token, "J22 Quote Co");
        long ownerId = ownerIdOf();

        JsonNode opportunity = json(postJson(token, "/api/v1/opportunities",
                "{\"companyId\":\"" + companyId + "\",\"name\":\"Quote pipeline\",\"value\":4000,"
                        + "\"currency\":\"USD\",\"stage\":\"RFQ_RECEIVED\"}")).path("data");
        JsonNode rfq = json(postJson(token, "/api/v1/rfqs",
                "{\"companyId\":\"" + companyId + "\",\"product\":\"PCB\",\"quantity\":500,"
                        + "\"opportunityId\":\"" + opportunity.path("id").asText() + "\","
                        + "\"createOpportunity\":false}")).path("data");
        String rfqCode = rfq.path("id").asText();

        MvcResult quoteCreated = postJson(token, "/api/v1/quotations",
                "{\"companyId\":\"" + companyId + "\",\"rfqId\":\"" + rfqCode + "\","
                        + "\"product\":\"PCB 4L ENIG\",\"quantity\":500,\"unitPrice\":2.3456,"
                        + "\"currency\":\"USD\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\"}");
        assertThat(statusOf(quoteCreated)).isEqualTo(201);
        JsonNode quote = json(quoteCreated).path("data");
        String quoteCode = quote.path("id").asText();
        assertThat(quoteCode).startsWith("QT-");
        assertThat(quote.path("status").asText()).isEqualTo("DRAFT");
        assertThat(quote.path("totalAmount").decimalValue()).isEqualByComparingTo("1172.80");
        assertThat(quote.path("version").asLong()).isEqualTo(1L);

        // 草稿编辑：版本匹配 → 200；旧版本 → 409
        MvcResult edited = putJson(token, "/api/v1/quotations/" + quoteCode,
                "{\"version\":1,\"product\":\"PCB 4L ENIG\",\"quantity\":600,\"unitPrice\":2.5,"
                        + "\"currency\":\"USD\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\"}");
        assertThat(statusOf(edited)).isEqualTo(200);
        assertThat(json(edited).path("data").path("totalAmount").decimalValue())
                .isEqualByComparingTo("1500.00");
        MvcResult stale = putJson(token, "/api/v1/quotations/" + quoteCode,
                "{\"version\":1,\"product\":\"PCB 4L ENIG\",\"quantity\":700,\"unitPrice\":2.5,"
                        + "\"currency\":\"USD\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\"}");
        assertThat(statusOf(stale)).isEqualTo(409);
        assertThat(json(stale).path("details").path("errorKey").asText()).isEqualTo("STALE_VERSION");

        // 发信任务必须属于同一客户：先造两个客户与两个发信任务
        long foreignCompany = createCompany(token, "J22 Other Co");
        long contactId = seedContact(ownerId, companyId);
        long accountId = seedAccount(ownerId, "quote-account");
        long approvalId = seedApproval(ownerId, "a");
        long foreignAccount = seedAccount(ownerId, "quote-account-foreign");
        long foreignApproval = seedApproval(ownerId, "b");
        long ownJob = seedSendJob(ownerId, accountId, companyId, contactId, approvalId, "own-job", "c");
        long foreignJob = seedSendJob(ownerId, foreignAccount, foreignCompany, contactId, foreignApproval,
                "foreign-job", "d");
        MvcResult wrongJob = postJson(token, "/api/v1/quotations/" + quoteCode + "/status",
                "{\"status\":\"SENT\",\"jobId\":" + foreignJob + "}");
        assertThat(statusOf(wrongJob)).isEqualTo(422);

        // 没有发信任务时必须写清发送方式
        MvcResult noProof = postJson(token, "/api/v1/quotations/" + quoteCode + "/status",
                "{\"status\":\"SENT\"}");
        assertThat(statusOf(noProof)).isEqualTo(422);

        // 同客户的发信任务（人工审批链路产出的 job）可以作为发送凭据
        MvcResult sent = postJson(token, "/api/v1/quotations/" + quoteCode + "/status",
                "{\"status\":\"SENT\",\"jobId\":" + ownJob + "}");
        assertThat(statusOf(sent)).isEqualTo(200);
        assertThat(json(sent).path("data").path("status").asText()).isEqualTo("SENT");
        assertThat(json(sent).path("data").path("sentAt").isNull()).isFalse();
        assertThat(json(sent).path("data").path("jobId").asText()).isEqualTo(String.valueOf(ownJob));

        // 联动：RFQ → QUOTED，商机 → QUOTATION_SENT
        assertThat(json(getJson(token, "/api/v1/rfqs/" + rfqCode)).path("data").path("status").asText())
                .isEqualTo("QUOTED");
        assertThat(json(getJson(token, "/api/v1/opportunities/" + opportunity.path("id").asText()))
                .path("data").path("stage").asText()).isEqualTo("QUOTATION_SENT");

        // 已发出的报价不可编辑
        MvcResult editSent = putJson(token, "/api/v1/quotations/" + quoteCode,
                "{\"version\":2,\"product\":\"PCB 4L ENIG\",\"quantity\":600,\"unitPrice\":2.5,"
                        + "\"currency\":\"USD\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\"}");
        assertThat(statusOf(editSent)).isEqualTo(409);

        // 接受 → 赢单建议
        MvcResult accepted = postJson(token, "/api/v1/quotations/" + quoteCode + "/status",
                "{\"status\":\"ACCEPTED\",\"note\":\"PO received\"}");
        assertThat(statusOf(accepted)).isEqualTo(200);
        JsonNode suggest = json(accepted).path("data").path("suggest");
        assertThat(suggest.path("stage").asText()).isEqualTo("WON");
        assertThat(suggest.path("opportunityId").asText()).isEqualTo(opportunity.path("id").asText());
        assertThat(suggest.path("value").decimalValue()).isEqualByComparingTo("1500.00");

        // 版本账本：创建 + 编辑至少两行快照
        long quoteId = jdbcTemplate.queryForObject(
                "SELECT id FROM quotations WHERE owner_id = ? AND code = ?", Long.class, ownerId, quoteCode);
        Integer snapshotCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quotation_versions WHERE quotation_id = ?", Integer.class, quoteId);
        assertThat(snapshotCount).isGreaterThanOrEqualTo(2);

        // 过期是派生的：用 SQL 把 valid_until 改到昨天（模拟时间流逝）
        jdbcTemplate.update("UPDATE quotations SET valid_until = CURRENT_DATE - 1 WHERE id = ?", quoteId);

        // 未结（SENT）与过期（EXPIRED）分开：EUR 仍有效 → openByCurrency；USD 过期 → EXPIRED
        JsonNode second = json(postJson(token, "/api/v1/quotations",
                "{\"companyId\":\"" + companyId + "\",\"product\":\"PCBA assembly\",\"quantity\":10,"
                        + "\"unitPrice\":100,\"currency\":\"EUR\",\"validUntil\":\""
                        + LocalDate.now().plusDays(10) + "\"}")).path("data");
        long secondId = jdbcTemplate.queryForObject(
                "SELECT id FROM quotations WHERE code = ?", Long.class, second.path("id").asText());
        jdbcTemplate.update("UPDATE quotations SET status = 'SENT', sent_at = now() WHERE id = ?", secondId);

        JsonNode expired = json(postJson(token, "/api/v1/quotations",
                "{\"companyId\":\"" + companyId + "\",\"product\":\"PCB expired sample\",\"quantity\":3,"
                        + "\"unitPrice\":50,\"currency\":\"USD\",\"validUntil\":\""
                        + LocalDate.now().plusDays(5) + "\"}")).path("data");
        long expiredId = jdbcTemplate.queryForObject(
                "SELECT id FROM quotations WHERE code = ?", Long.class, expired.path("id").asText());
        jdbcTemplate.update("UPDATE quotations SET status = 'SENT', sent_at = now(), valid_until = CURRENT_DATE - 2"
                + " WHERE id = ?", expiredId);

        JsonNode list = json(getJson(token, "/api/v1/quotations?size=100")).path("data");
        assertThat(list.path("stats").path("EXPIRED").asLong()).isEqualTo(1L);
        assertThat(list.path("stats").path("SENT").asLong()).isEqualTo(1L);
        assertThat(list.path("stats").path("ACCEPTED").asLong()).isEqualTo(1L);
        assertThat(list.path("acceptedByCurrency").path("USD").decimalValue())
                .isEqualByComparingTo("1500.00");
        assertThat(list.path("openByCurrency").path("EUR").decimalValue())
                .isEqualByComparingTo("1000.00");
        assertThat(list.path("currencies").size()).isEqualTo(5);

        // 历史可追溯：报价事件至少 4 条（创建/编辑/发出/接受）
        JsonNode quoteDetail = json(getJson(token, "/api/v1/quotations/" + quoteCode)).path("data");
        assertThat(quoteDetail.path("history").size()).isGreaterThanOrEqualTo(4);
        assertThat(quoteDetail.path("version").asLong()).isGreaterThanOrEqualTo(3L);
    }

    // ------------------------------------------------------------------ helpers

    private long seedContact(long ownerId, long companyId) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO contacts (id, owner_id, company_id, full_name, source, version)"
                + " VALUES (?, ?, ?, 'J22 Buyer', 'MANUAL', 1)", id, ownerId, companyId);
        return id;
    }

    private long seedAccount(long ownerId, String name) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_accounts (id, owner_id, account_name, email_address, smtp_host)"
                        + " VALUES (?, ?, ?, ?, 'smtp.example')",
                id, ownerId, name, name + "@example.invalid");
        return id;
    }

    private long seedApproval(long ownerId, String seed) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_approvals (id, owner_id, approver_id, fingerprint, snapshot,"
                        + " expires_at) VALUES (?, ?, ?, ?, '{}'::jsonb, now() + interval '1 day')",
                id, ownerId, ownerId, hex(seed));
        return id;
    }

    private long seedSendJob(long ownerId, long accountId, long companyId, long contactId, long approvalId,
                             String idempotencyKey, String seed) {
        long id = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_send_jobs (id, owner_id, account_id, company_id, contact_id,"
                        + " to_email, subject, body, approval_id, fingerprint, idempotency_key)"
                        + " VALUES (?, ?, ?, ?, ?, 'buyer@quote.example', 'Quotation', 'Body', ?, ?, ?)",
                id, ownerId, accountId, companyId, contactId, approvalId, hex(seed), idempotencyKey);
        return id;
    }

    /** 64 位十六进制指纹（表上有 CHECK 约束）。 */
    private static String hex(String seed) {
        String base = (seed + "00000000000000000000000000000000").repeat(2);
        return base.substring(0, 64);
    }

    private long ownerIdOf() {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, OWNER_EMAIL);
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + OWNER_EMAIL + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return json(result).path("data").path("accessToken").asText();
    }

    private long createCompany(String token, String name) throws Exception {
        MvcResult result = postJson(token, "/api/v1/companies",
                "{\"companyName\":\"" + name + "\",\"website\":\"https://" + Math.abs(name.hashCode())
                        + ".example\",\"countryCode\":\"US\",\"source\":\"MANUAL\","
                        + "\"sourceNote\":\"J22 integration test\"}");
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("id").asLong();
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

    private int statusOf(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
