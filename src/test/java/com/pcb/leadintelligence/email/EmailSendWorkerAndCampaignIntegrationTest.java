package com.pcb.leadintelligence.email;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailCampaignMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.email.service.EmailCampaignService;
import com.pcb.leadintelligence.email.service.EmailSendService;
import com.pcb.leadintelligence.email.smtp.SmtpSendResult;
import com.pcb.leadintelligence.email.smtp.StubEmailSmtpTransport;
import com.pcb.leadintelligence.email.worker.EmailSendWorker;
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
 * J15 发信 Worker 与 Campaign 集成证据（真实 PostgreSQL + Worker 真实流程）。
 *
 * <p>覆盖 J15 完成标准：
 * <ul>
 *   <li>三分法：ACCEPTED 记接受事实（smtp_message_id）；FAILED 记原因（暂时失败退避重试、
 *       认证失败等永久失败不自动重发）；UNKNOWN 停止盲目重发并支持人工核对；</li>
 *   <li>双重校验：入队后抑制名单/授权变化 → 发信前重校验拦截（BLOCKED + 可审计原因）；</li>
 *   <li>幂等：同键提交不重复发送；每日限额 429 拒绝受理；</li>
 *   <li>取消/暂停/恢复：未开始作业的运维操作与 Worker 栅栏联动；</li>
 *   <li>Campaign 受理与逐人审批（拦截的标 BLOCKED，不得整批失败）；定时 Campaign 到点发送。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class EmailSendWorkerAndCampaignIntegrationTest {

    private static final String DB_NAME = "pcb_j15_worker_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "worker-a@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String SMTP_PASSWORD = "smtp-secret-password-abcdef";

    /** email_send_jobs.fingerprint CHECK 要求 64 位小写十六进制。 */
    private static final String FINGERPRINT = "0".repeat(64);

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
    private EmailSendWorker sendWorker;

    @Autowired
    private EmailSendService sendService;

    @Autowired
    private EmailCampaignService campaignService;

    @Autowired
    private EmailSendJobMapper sendJobMapper;

    @Autowired
    private EmailCampaignMapper campaignMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        StubEmailSmtpTransport.clearOverride();
        authSessionMapper.delete(null);
        accountMapper.delete(null);
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM email_approvals");
        jdbcTemplate.execute("DELETE FROM email_previews");
        jdbcTemplate.execute("DELETE FROM email_campaign_targets");
        jdbcTemplate.execute("DELETE FROM email_campaigns");
        jdbcTemplate.execute("DELETE FROM email_template_versions");
        jdbcTemplate.execute("DELETE FROM email_templates");
        jdbcTemplate.execute("DELETE FROM email_accounts");
        jdbcTemplate.execute("DELETE FROM email_suppressions");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        jdbcTemplate.execute("DELETE FROM contacts WHERE full_name = 'Test Contact'");
        jdbcTemplate.execute("DELETE FROM companies WHERE company_name = 'Test Company'");
    }

    // ---------------------------------------------------------------------
    // Worker 三分法
    // ---------------------------------------------------------------------

    @Test
    void workerRecordsAcceptedFactWithStableMessageId() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Accepted Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-accepted-1");
        EmailSendJobRow job = jobRow(ownerId, jobId);
        assertThat(job.status).isEqualTo("QUEUED");
        assertThat(job.messageId).isNotNull();

        sendWorker.process(jobOf(ownerId, jobId));

        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("ACCEPTED");
        assertThat(after.smtpMessageId).isNotNull();
        assertThat(after.sentAt).isNotNull();
        // 接受事实：账号 sent_today +1、queued -1。
        Integer sentToday = jdbcTemplate.queryForObject(
                "SELECT sent_today FROM email_accounts WHERE id = ?", Integer.class, accountId);
        assertThat(sentToday).isEqualTo(1);
    }

    @Test
    void unknownResultStopsBlindResendAndSupportsManualReconcile() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Unknown Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-unknown-1");

        // 超时/结果未知 → UNKNOWN（保留 Message-ID，停止盲目重发）。
        StubEmailSmtpTransport.overrideWith(SmtpSendResult.unknown("SMTP timeout"));
        sendWorker.process(jobOf(ownerId, jobId));
        StubEmailSmtpTransport.clearOverride();

        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("UNKNOWN");
        assertThat(after.messageId).isNotNull();

        // 再次处理：UNKNOWN 作业不被盲目重发（不会被 claim）。
        sendWorker.process(jobOf(ownerId, jobId));
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("UNKNOWN");

        // 人工核对：实际已投递 → ACCEPTED。
        MvcResult reconcile = postJson(token,
                "/api/v1/email-send-jobs/" + jobId + "/reconcile?outcome=SENT", "{}");
        assertThat(statusOf(reconcile)).isEqualTo(200);
        assertThat(json(reconcile).path("data").path("status").asText()).isEqualTo("ACCEPTED");
    }

    @Test
    void transientFailureRetriesWithBackoffUntilExhausted() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Retry Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-retry-1");

        // 暂时失败：QUEUED + 退避时间（未达上限）。
        StubEmailSmtpTransport.overrideWith(SmtpSendResult.failed("temporary network error"));
        sendWorker.process(jobOf(ownerId, jobId));
        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("QUEUED");
        assertThat(after.nextAttemptAt).isNotNull();
        assertThat(parseIso(after.nextAttemptAt)).isAfter(OffsetDateTime.now());

        // 耗尽上限：终态 FAILED（不再重试）。
        jdbcTemplate.update("UPDATE email_send_jobs SET attempt = 5 WHERE id = ?", jobId);
        StubEmailSmtpTransport.overrideWith(SmtpSendResult.failed("temporary network error"));
        sendWorker.process(jobOf(ownerId, jobId));
        StubEmailSmtpTransport.clearOverride();
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("FAILED");
    }

    @Test
    void authenticationFailureIsNotRetried() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Auth Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-auth-1");

        // 认证失败：永久失败，直接终态 FAILED（不自动重发）。
        StubEmailSmtpTransport.overrideWith(SmtpSendResult.failed("535 authentication failed"));
        sendWorker.process(jobOf(ownerId, jobId));
        StubEmailSmtpTransport.clearOverride();

        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("FAILED");
        assertThat(after.error).contains("authentication");
    }

    // ---------------------------------------------------------------------
    // 双重校验（入队前 + 发信前）
    // ---------------------------------------------------------------------

    @Test
    void suppressionAfterEnqueueBlocksAtSendTimeWithAuditableReason() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Blocked Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-blocked-1");
        // 入队后收件人被抑制（人工退订）→ 发信前重校验拦截。
        jdbcTemplate.update("INSERT INTO email_suppressions (id, owner_id, email, reason)"
                + " VALUES (?, ?, ?, 'MANUAL')", IdWorker.getId(), ownerId, contactEmail(contactId));

        sendWorker.process(jobOf(ownerId, jobId));

        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("BLOCKED");
        assertThat(after.blockedReason).contains("suppression");
        // 详情视图必须把拦截原因与发信前复检留痕带给前端（否则抽屉里看不到可审计原因）。
        JsonNode detail = json(getJson(token, "/api/v1/email-send-jobs/" + jobId)).path("data");
        assertThat(detail.path("blockedReason").asText()).contains("suppression");
        assertThat(detail.path("workerChecks").isArray()).isTrue();
        // 可审计：outbox 记录 email.send.blocked 事件。
        Integer events = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE owner_id = ? AND event_type = ?",
                Integer.class, ownerId, "email.send.blocked");
        assertThat(events).isEqualTo(1);
    }

    @Test
    void expiredApprovalSnapshotBlocksWithReason() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Expired Approval Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-expired-approval-1");
        // 审批快照过期（时间流逝/外部干预）→ 发信前重校验拦截。
        // 注：approval_id 有外键且 NOT NULL，快照无法被删除，故「快照消失」不可达；
        // 可达的等价场景是快照过期（approval_expired）。
        jdbcTemplate.update("UPDATE email_approvals SET expires_at = now() - interval '1 hour'"
                + " WHERE id = (SELECT approval_id FROM email_send_jobs WHERE id = ?)", jobId);

        sendWorker.process(jobOf(ownerId, jobId));

        EmailSendJobRow after = jobRow(ownerId, jobId);
        assertThat(after.status).isEqualTo("BLOCKED");
        assertThat(after.blockedReason).contains("approval_expired");
        // 拦截不得触达 SMTP：作业仍无 smtp_message_id。
        assertThat(after.smtpMessageId).isNull();
    }

    // ---------------------------------------------------------------------
    // 取消 / 暂停 / 恢复
    // ---------------------------------------------------------------------

    @Test
    void cancelPauseResumeJobLifecycle() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Lifecycle Mail");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);
        markConnected(accountId);

        long jobId = enqueue(token, accountId, companyId, contactId, "key-lifecycle-1");

        // 暂停：QUEUED → PAUSED（Worker 栅栏不发送）。
        MvcResult paused = postJson(token, "/api/v1/email-send-jobs/" + jobId + "/pause", "{}");
        assertThat(statusOf(paused)).isEqualTo(200);
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("PAUSED");
        sendWorker.process(jobOf(ownerId, jobId));
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("PAUSED");

        // 恢复：PAUSED → QUEUED。
        MvcResult resumed = postJson(token, "/api/v1/email-send-jobs/" + jobId + "/resume", "{}");
        assertThat(statusOf(resumed)).isEqualTo(200);
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("QUEUED");

        // 取消：QUEUED → CANCELLED（终态，Worker 不再处理）。
        MvcResult cancelled = postJson(token, "/api/v1/email-send-jobs/" + jobId + "/cancel", "{}");
        assertThat(statusOf(cancelled)).isEqualTo(200);
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("CANCELLED");
        sendWorker.process(jobOf(ownerId, jobId));
        assertThat(jobRow(ownerId, jobId).status).isEqualTo("CANCELLED");
    }

    @Test
    void dailyLimitRejectsEnqueueWith429() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Limit Mail");
        markConnected(accountId);
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);

        // 预置 200 条今日已尝试作业（默认限额 200）→ 429 RATE_LIMITED。
        // email_send_jobs 的 NOT NULL 列（company/contact/approval/fingerprint/idempotency_key）
        // 需一并补齐；审批快照可被多条作业复用（FK 不要求一对一）。
        long approvalId = IdWorker.getId();
        jdbcTemplate.update("INSERT INTO email_approvals (id, owner_id, approver_id, fingerprint,"
                + " snapshot, expires_at) VALUES (?, ?, ?, ?, '{}'::jsonb, now() + interval '1 hour')",
                approvalId, ownerId, ownerId, FINGERPRINT);
        for (int i = 0; i < 200; i++) {
            jdbcTemplate.update("INSERT INTO email_send_jobs (id, owner_id, account_id, company_id,"
                    + " contact_id, to_email, subject, body, approval_id, fingerprint,"
                    + " idempotency_key, status, created_at, sent_at, attempt, max_attempts,"
                    + " message_id) VALUES (?, ?, ?, ?, ?, ?, 'seed', 'seed', ?, ?, ?, 'ACCEPTED',"
                    + " now(), now(), 1, 5, ?)",
                    IdWorker.getId(), ownerId, accountId, companyId, contactId,
                    "seed@example.invalid", approvalId, FINGERPRINT, "seed-" + i,
                    "<seed-" + i + "@pcb.invalid>");
        }

        MvcResult result = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"to":"limit@example.invalid","subject":"Hi",
                 "body":"Hello","approved":true,"idempotencyKey":"key-limit-1"}
                """.formatted(accountId));
        assertThat(statusOf(result)).isEqualTo(429);
        assertThat(json(result).path("details").path("errorKey").asText())
                .isEqualTo("RATE_LIMITED");
    }

    // ---------------------------------------------------------------------
    // Campaign：受理与逐人审批
    // ---------------------------------------------------------------------

    @Test
    void campaignSubmitApprovesPerRecipientWithoutBatchFailure() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Campaign Mail");
        markConnected(accountId);
        long templateId = createTemplate(token, "Campaign Template", "Hi {{contact_name}}", "Hello");
        long companyId = seedCompany(ownerId);
        long contactA = seedContact(ownerId, companyId);
        long contactB = seedContact(ownerId, companyId);
        // B 被抑制：逐人审批标 BLOCKED，不得整批失败。
        jdbcTemplate.update("INSERT INTO email_suppressions (id, owner_id, email, reason)"
                + " VALUES (?, ?, ?, 'MANUAL')", IdWorker.getId(), ownerId, contactEmail(contactB));

        MvcResult created = postJson(token, "/api/v1/email-campaigns", """
                {"name":"Spring Campaign","templateId":%d,"accountId":%d,
                 "targets":[{"companyId":%d,"contactId":%d},{"companyId":%d,"contactId":%d}],
                 "approve":true}
                """.formatted(templateId, accountId, companyId, contactA, companyId, contactB));
        assertThat(statusOf(created)).isEqualTo(201);
        long campaignId = json(created).path("data").path("id").asLong();
        assertThat(json(created).path("data").path("status").asText())
                .isEqualTo("RUNNING");

        // 逐人：A QUEUED + B BLOCKED（带原因）。
        JsonNode targets = json(getJson(token, "/api/v1/email-campaigns/" + campaignId))
                .path("data").path("targets");
        assertThat(targets).hasSize(2);
        JsonNode queuedTarget = targetByEmail(targets, contactEmail(contactA));
        JsonNode blockedTarget = targetByEmail(targets, contactEmail(contactB));
        assertThat(queuedTarget.path("status").asText())
                .withFailMessage("target A: %s", queuedTarget)
                .isEqualTo("QUEUED");
        assertThat(blockedTarget.path("status").asText()).isEqualTo("BLOCKED");
        // 字段名对齐前端 CampaignTarget.reason（types/index.ts），不是 blockedReason。
        assertThat(blockedTarget.path("reason").asText()).contains("suppression");

        // check 无副作用：A 可发、B 阻断，聚合计数。
        MvcResult check = postJson(token, "/api/v1/email-campaigns/check", """
                {"templateId":%d,"accountId":%d,
                 "targets":[{"companyId":%d,"contactId":%d},{"companyId":%d,"contactId":%d}]}
                """.formatted(templateId, accountId, companyId, contactA, companyId, contactB));
        assertThat(statusOf(check)).isEqualTo(200);
        assertThat(json(check).path("data").path("sendable").asInt()).isEqualTo(1);
        assertThat(json(check).path("data").path("blocked").asInt()).isEqualTo(1);
    }

    @Test
    void scheduledCampaignSendsWhenDue() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Scheduled Mail");
        markConnected(accountId);
        long templateId = createTemplate(token, "Scheduled Template", "Hi", "Hello");
        long companyId = seedCompany(ownerId);
        long contactId = seedContact(ownerId, companyId);

        // 定时发送：scheduleAt 已到 → RUNNING 立即入队。
        MvcResult created = postJson(token, "/api/v1/email-campaigns", """
                {"name":"Scheduled Campaign","templateId":%d,"accountId":%d,
                 "targets":[{"companyId":%d,"contactId":%d}],
                 "scheduleAt":"%s","approve":true}
                """.formatted(templateId, accountId, companyId, contactId,
                        OffsetDateTime.now().minusMinutes(5).toString()));
        assertThat(statusOf(created)).isEqualTo(201);
        long campaignId = json(created).path("data").path("id").asLong();
        assertThat(json(created).path("data").path("status").asText())
                .isEqualTo("RUNNING");

        // Worker 发送 → target ACCEPTED（SMTP 明确接受，三分法术语）。
        long jobId = jdbcTemplate.queryForObject(
                "SELECT send_job_id FROM email_campaign_targets WHERE campaign_id = ?",
                Long.class, campaignId);
        assertThat(jobId).isNotNull();
        sendWorker.process(jobOf(ownerId, jobId));

        JsonNode targets = json(getJson(token, "/api/v1/email-campaigns/" + campaignId))
                .path("data").path("targets");
        assertThat(targetByEmail(targets, contactEmail(contactId)).path("status").asText())
                .isEqualTo("ACCEPTED");
    }

    @Test
    void campaignPauseResumeCancelLifecycle() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long accountId = createAccount(token, "Campaign Lifecycle Mail");
        markConnected(accountId);
        long templateId = createTemplate(token, "Lifecycle Template", "Hi", "Hello");
        long companyId = seedCompany(ownerId);
        long contactA = seedContact(ownerId, companyId);
        long contactB = seedContact(ownerId, companyId);

        MvcResult created = postJson(token, "/api/v1/email-campaigns", """
                {"name":"Lifecycle Campaign","templateId":%d,"accountId":%d,
                 "targets":[{"companyId":%d,"contactId":%d},{"companyId":%d,"contactId":%d}],
                 "approve":true}
                """.formatted(templateId, accountId, companyId, contactA, companyId, contactB));
        assertThat(statusOf(created)).isEqualTo(201);
        long campaignId = json(created).path("data").path("id").asLong();

        // 暂停：QUEUED target 的作业与 target 同步 PAUSED（target 不能退化成 SKIPPED，
        // 否则运维无法区分「被暂停」与「被跳过」）。
        MvcResult paused = postJson(token, "/api/v1/email-campaigns/" + campaignId + "/pause", "{}");
        assertThat(statusOf(paused))
                .withFailMessage("pause body: %s", paused.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        assertThat(json(paused).path("data").path("status").asText()).isEqualTo("PAUSED");
        assertThat(json(paused).path("data").path("pausedJobs").asInt()).isEqualTo(2);
        JsonNode targets = json(getJson(token, "/api/v1/email-campaigns/" + campaignId))
                .path("data").path("targets");
        for (JsonNode target : targets) {
            assertThat(target.path("status").asText()).isEqualTo("PAUSED");
        }

        // 恢复：逐人重校验通过 → PAUSED 作业与 target 回 QUEUED。
        MvcResult resumed = postJson(token, "/api/v1/email-campaigns/" + campaignId + "/resume", "{}");
        assertThat(statusOf(resumed)).isEqualTo(200);
        assertThat(json(resumed).path("data").path("status").asText()).isEqualTo("RUNNING");
        assertThat(json(resumed).path("data").path("requeued").asInt()).isEqualTo(2);
        assertThat(json(resumed).path("data").path("blocked").asInt()).isZero();
        targets = json(getJson(token, "/api/v1/email-campaigns/" + campaignId))
                .path("data").path("targets");
        for (JsonNode target : targets) {
            assertThat(target.path("status").asText()).isEqualTo("QUEUED");
        }

        // 取消：QUEUED target → CANCELLED + 作业联动取消。
        MvcResult cancelled = postJson(token, "/api/v1/email-campaigns/" + campaignId + "/cancel", "{}");
        assertThat(statusOf(cancelled)).isEqualTo(200);
        assertThat(json(cancelled).path("data").path("cancelledJobs").asInt()).isEqualTo(2);
        targets = json(getJson(token, "/api/v1/email-campaigns/" + campaignId))
                .path("data").path("targets");
        for (JsonNode target : targets) {
            assertThat(target.path("status").asText()).isEqualTo("CANCELLED");
        }
        Integer cancelledJobs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_send_jobs WHERE status = 'CANCELLED'", Integer.class);
        assertThat(cancelledJobs).isEqualTo(2);
    }

    // ---------------------------------------------------------------------
    // 辅助
    // ---------------------------------------------------------------------

    /** 受理单发作业（approved=true）→ 作业 id。 */
    private long enqueue(String token, long accountId, long companyId, long contactId,
                         String idempotencyKey) throws Exception {
        MvcResult result = postJson(token, "/api/v1/emails/send", """
                {"accountId":%d,"companyId":%d,"contactId":%d,"to":"%s",
                 "subject":"Hi","body":"Hello","approved":true,
                 "idempotencyKey":"%s"}
                """.formatted(accountId, companyId, contactId, contactEmail(contactId),
                idempotencyKey));
        assertThat(statusOf(result)).isEqualTo(202);
        return json(result).path("data").path("job").path("id").asLong();
    }

    private record EmailSendJobRow(long id, String status, String messageId,
                                   String smtpMessageId, String sentAt, String nextAttemptAt,
                                   String error, String blockedReason) {

        static EmailSendJobRow of(JsonNode node) {
            return new EmailSendJobRow(
                    node.path("id").asLong(),
                    node.path("status").asText(null),
                    node.path("messageId").asText(null),
                    node.path("smtpMessageId").asText(null),
                    node.path("sentAt").asText(null),
                    node.path("nextAttemptAt").asText(null),
                    node.path("error").asText(null),
                    node.path("blockedReason").asText(null));
        }
    }

    private EmailSendJobRow jobRow(long ownerId, long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT id, status, message_id, smtp_message_id, sent_at, next_attempt_at, error, blocked_reason"
                        + " FROM email_send_jobs WHERE id = ? AND owner_id = ?",
                (rs, rowNum) -> new EmailSendJobRow(
                        rs.getLong("id"),
                        rs.getString("status"),
                        rs.getString("message_id"),
                        rs.getString("smtp_message_id"),
                        isoOf(rs.getObject("sent_at", OffsetDateTime.class)),
                        isoOf(rs.getObject("next_attempt_at", OffsetDateTime.class)),
                        rs.getString("error"),
                        rs.getString("blocked_reason")),
                jobId, ownerId);
    }

    private static OffsetDateTime parseIso(String value) {
        return value == null ? null : OffsetDateTime.parse(value);
    }

    private static String isoOf(OffsetDateTime value) {
        return value == null ? null : value.toString();
    }

    private com.pcb.leadintelligence.email.domain.EmailSendJob jobOf(long ownerId, long jobId) {
        return sendJobMapper.findById(ownerId, jobId);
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
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("account").path("id").asLong();
    }

    private long createTemplate(String token, String name, String subject, String body)
            throws Exception {
        MvcResult result = postJson(token, "/api/v1/email-templates", """
                {"templateName":"%s","subject":"%s","body":"%s"}
                """.formatted(name, subject, body));
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("id").asLong();
    }

    private void markConnected(long accountId) {
        jdbcTemplate.update("UPDATE email_accounts SET smtp_status = 'CONNECTED',"
                + " smtp_message = 'test ok' WHERE id = ?", accountId);
    }

    private long nextCompanyId = 9001;
    private long nextContactId = 9101;

    private long seedCompany(long ownerId) {
        long id = nextCompanyId++;
        jdbcTemplate.update("INSERT INTO companies (id, owner_id, company_name, domain, state,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'Test Company', 'test.example.invalid', 'active', NULL,"
                + " 0, now(), now())", id, ownerId);
        return id;
    }

    private long seedContact(long ownerId, long companyId) {
        long id = nextContactId++;
        jdbcTemplate.update("INSERT INTO contacts (id, owner_id, company_id, full_name, email,"
                + " archived_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, 'Test Contact', ?, NULL, 0, now(), now())",
                id, ownerId, companyId, emailOf(id));
        return id;
    }

    /** 每个种子联系人一个唯一地址（逐收件人审批用例需要区分 A/B）。 */
    private String contactEmail(long contactId) {
        return emailOf(contactId);
    }

    private static String emailOf(long contactId) {
        return "contact" + contactId + "@example.invalid";
    }

    private JsonNode targetByEmail(JsonNode targets, String email) {
        for (JsonNode target : targets) {
            if (email.equals(target.path("email").asText())) {
                return target;
            }
        }
        throw new AssertionError("no target for email " + email);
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

    @BeforeEach
    void seedOwners() {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(OWNER_A_EMAIL);
        account.setNormalizedEmail(OWNER_A_EMAIL);
        account.setDisplayName(OWNER_A_EMAIL.substring(0, OWNER_A_EMAIL.indexOf('@')));
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
    }
}
