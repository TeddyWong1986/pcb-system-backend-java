package com.pcb.leadintelligence.analytics;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.analytics.service.AnalyticsService;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.CompanySourceMapper;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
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
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J23 Analytics 扩展报表的端到端证据（真实 PostgreSQL，MockMvc 走完整安全过滤器链）。
 *
 * <p>覆盖 Q-23 的对账要求：固定数据下多来源、空分母、抑制与重复事件分别与 SQL 对账；
 * 归档公司不进 cohort；下钻（公司列表 source 筛选）与报表一致；Q-31 的查询预算
 * （与行数无关的固定 SELECT 条数）；指标字典带版本且被三个报表共同引用。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(AnalyticsEndpointIntegrationTest.SelectCounterConfig.class)
class AnalyticsEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j23_analytics_" + System.nanoTime();

    private static final String OWNER_EMAIL = "owner-analytics@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    private static final String SEED_FINGERPRINT =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** 来源表现固定 2 条 SELECT：cohort 聚合 + 来源能力。 */
    private static final int SOURCE_SELECTS = 2;
    /** 邮件表现固定 8 条 SELECT：合计/抑制/回复归属/每日发信/每日回复/模板/账号作业/账号。 */
    private static final int EMAIL_SELECTS = 8;
    /** 转化漏斗固定 2 条 SELECT：漏斗 + 等级。 */
    private static final int CONVERSION_SELECTS = 2;

    static final AtomicInteger selectCount = new AtomicInteger();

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
    private CompanyMapper companyMapper;

    @Autowired
    private AuditEventMapper auditEventMapper;

    @Autowired
    private ContactMapper contactMapper;

    @Autowired
    private CompanySourceMapper companySourceMapper;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Autowired
    private AnalyticsService analyticsService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private long ownerId;

    @BeforeEach
    void resetState() {
        jdbcTemplate.update("DELETE FROM quotation_versions");
        jdbcTemplate.update("DELETE FROM quotations");
        jdbcTemplate.update("DELETE FROM rfqs");
        jdbcTemplate.update("DELETE FROM opportunities");
        jdbcTemplate.update("DELETE FROM email_send_jobs");
        jdbcTemplate.update("DELETE FROM email_inbox_messages");
        jdbcTemplate.update("DELETE FROM email_suppressions");
        jdbcTemplate.update("DELETE FROM email_templates");
        jdbcTemplate.update("DELETE FROM email_accounts");
        jdbcTemplate.update("DELETE FROM lead_sources");
        companySourceMapper.delete(null);
        contactMapper.delete(null);
        auditEventMapper.delete(null);
        companyMapper.delete(null);
        jdbcTemplate.update("DELETE FROM auth_sessions");
        jdbcTemplate.update("DELETE FROM users");
        selectCount.set(0);
        ownerId = seedOwner();
    }

    // ------------------------------------------------------------ 多来源对账

    @Test
    void sourcePerformanceReconcilesMultipleSourcesWithSql() throws Exception {
        long googleA = seedCompany("Google A", "DE", "A", "QUALIFIED", "GOOGLE", false);
        long googleB = seedCompany("Google B", "DE", null, "NEW", "GOOGLE", false);
        seedCompany("Website A", "US", "B", "CONTACTED", "WEBSITE", false);
        seedCompany("Customs A", "DE", "C", "NEW", "CUSTOMS", true); // 归档：不进 cohort
        long accountId = seedAccount("analytics-send@example.invalid");
        long templateId = seedTemplate("First outreach");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        // 重复事件：同一公司两封受理邮件 + 两封入站回复，只应计 1 次 contacted / replied。
        seedJob(accountId, googleA, templateId, "ACCEPTED", now.minusHours(3));
        seedJob(accountId, googleA, templateId, "ACCEPTED", now.minusHours(2));
        seedJob(accountId, googleB, templateId, "FAILED", now.minusHours(1));
        seedInbox(googleA, "reply-1@example.invalid", now.minusHours(1));
        seedInbox(googleA, "reply-2@example.invalid", now.minusMinutes(30));
        // 商机：Google B 两个商机（一个 WON），Website A 一个 RFQ。
        long oppGoogle = seedOpportunity(googleB, "Google B deal", "WON");
        seedOpportunity(googleB, "Google B rfq", "RFQ_RECEIVED");
        seedOpportunity(companyByName("Website A"), "Website rfq", "RFQ_RECEIVED");

        JsonNode data = data(getAnalytics("/api/v1/analytics/source-performance?days=all", login()));

        JsonNode google = rowOf(data.path("rows"), "GOOGLE");
        assertThat(google.path("leads").asLong()).isEqualTo(2);
        assertThat(google.path("qualified").asLong()).isEqualTo(1);
        assertThat(google.path("contacted").asLong()).isEqualTo(1); // 两封受理只计 1 家
        assertThat(google.path("replied").asLong()).isEqualTo(1);
        assertThat(google.path("opportunities").asLong()).isEqualTo(2);
        assertThat(google.path("won").asLong()).isEqualTo(1);
        assertThat(google.path("conversionRate").asDouble()).isEqualTo(50.0);

        JsonNode website = rowOf(data.path("rows"), "WEBSITE");
        assertThat(website.path("leads").asLong()).isEqualTo(1);
        assertThat(website.path("opportunities").asLong()).isEqualTo(1);
        assertThat(website.path("won").asLong()).isZero();

        // 空分母：无线索的来源仍显示（能力列），conversionRate 为 null 而不是 0%。
        JsonNode customs = rowOf(data.path("rows"), "CUSTOMS");
        assertThat(customs.path("leads").asLong()).isZero();
        assertThat(customs.path("conversionRate").isNull()).isTrue();
        assertThat(customs.has("conversionRate")).isTrue();
        assertThat(customs.path("capability").isNull()).isTrue(); // 未配置 → 用户导入

        long rowsTotal = 0;
        for (JsonNode row : data.path("rows")) {
            rowsTotal += row.path("leads").asLong();
        }
        assertThat(data.path("total").asLong()).isEqualTo(rowsTotal).isEqualTo(3);

        // 固定数据 SQL 对账：cohort 与各指标逐项相等。
        Long sqlLeads = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM companies
                 WHERE owner_id = ? AND source = 'GOOGLE' AND archived_at IS NULL
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(google.path("leads").asLong()).isEqualTo(sqlLeads);

        Long sqlContacted = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT c.id)
                  FROM companies c
                  JOIN email_send_jobs j ON j.company_id = c.id AND j.owner_id = c.owner_id
                 WHERE c.owner_id = ? AND c.source = 'GOOGLE' AND c.archived_at IS NULL
                   AND j.status = 'ACCEPTED'
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(google.path("contacted").asLong()).isEqualTo(sqlContacted);

        Long sqlReplied = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT c.id)
                  FROM companies c
                  JOIN email_inbox_messages m ON m.company_id = c.id AND m.owner_id = c.owner_id
                 WHERE c.owner_id = ? AND c.source = 'GOOGLE' AND c.archived_at IS NULL
                   AND m.direction = 'INBOUND'
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(google.path("replied").asLong()).isEqualTo(sqlReplied);

        Long sqlWon = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT c.id)
                  FROM companies c
                  LEFT JOIN opportunities o ON o.company_id = c.id AND o.owner_id = c.owner_id
                 WHERE c.owner_id = ? AND c.source = 'GOOGLE' AND c.archived_at IS NULL
                   AND (c.lead_status = 'WON' OR o.stage = 'WON')
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(google.path("won").asLong()).isEqualTo(sqlWon);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT stage FROM opportunities WHERE id = ?", String.class, oppGoogle)).isEqualTo("WON");
    }

    @Test
    void sourcePerformanceShowsCapabilityDerivedFromSourceConfig() throws Exception {
        seedCompany("Website A", "DE", null, "NEW", "WEBSITE", false);
        seedSource("Website collector", "WEBSITE", "mock", "OK");
        seedSource("Customs vendor", "CUSTOMS", "licensed-vendor", null);

        JsonNode data = data(getAnalytics("/api/v1/analytics/source-performance?days=all", login()));

        assertThat(rowOf(data.path("rows"), "WEBSITE").path("capability").asText()).isEqualTo("IMPLEMENTED");
        assertThat(rowOf(data.path("rows"), "CUSTOMS").path("capability").asText()).isEqualTo("CONFIGURED");
        assertThat(rowOf(data.path("rows"), "GOOGLE").path("capability").isNull()).isTrue();
    }

    // ------------------------------------------------------------ 邮件表现

    @Test
    void emailPerformanceReconcilesSuppressionsAndDuplicatesWithSql() throws Exception {
        long companyA = seedCompany("Mail A", "DE", "A", "CONTACTED", "WEBSITE", false);
        long companyB = seedCompany("Mail B", "US", null, "NEW", "GOOGLE", false);
        long accountOne = seedAccount("one@example.invalid");
        long accountTwo = seedAccount("two@example.invalid");
        long templateId = seedTemplate("First outreach");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        seedJobWithAccount(accountOne, companyA, templateId, "ACCEPTED", now.minusHours(5), now.minusHours(5));
        seedJobWithAccount(accountOne, companyA, templateId, "ACCEPTED", now.minusHours(4), now.minusHours(4));
        seedJobWithAccount(accountOne, companyB, templateId, "FAILED", now.minusHours(3), null);
        seedJobWithAccount(accountTwo, companyB, templateId, "UNKNOWN", now.minusHours(2), null);
        seedJobWithAccount(accountTwo, companyB, templateId, "QUEUED", now.minusHours(1), null);
        // 两封同公司入站回复（重复事件）+ 一封无法归属的回复。
        seedInbox(companyA, "reply-a1@example.invalid", now.minusHours(3));
        seedInbox(companyA, "reply-a2@example.invalid", now.minusHours(2));
        jdbcTemplate.update("""
                INSERT INTO email_inbox_messages (id, owner_id, message_id, from_email, subject,
                                                  received_at, status, direction)
                VALUES (?, ?, ?, 'orphan@example.invalid', 'Re: orphan', ?, 'UNHANDLED', 'INBOUND')
                """, IdWorker.getId(), ownerId, "orphan-" + IdWorker.getId(), now.minusHours(1));
        seedSuppression("a@example.invalid", "UNSUBSCRIBED", now.minusHours(2), null);
        seedSuppression("b@example.invalid", "BOUNCED", now.minusHours(2), null);
        seedSuppression("c@example.invalid", "UNSUBSCRIBED", now.minusHours(2), now.minusHours(1)); // 已移除

        JsonNode data = data(getAnalytics("/api/v1/analytics/email-performance?days=all", login()));

        assertThat(data.path("sent").asLong()).isEqualTo(4); // ACCEPTED×2 + FAILED + UNKNOWN
        assertThat(data.path("accepted").asLong()).isEqualTo(2);
        assertThat(data.path("failed").asLong()).isEqualTo(1);
        assertThat(data.path("unknown").asLong()).isEqualTo(1);
        assertThat(data.path("replies").asLong()).isEqualTo(3);
        assertThat(data.path("unsubscribes").asLong()).isEqualTo(1);
        assertThat(data.path("bounced").asLong()).isEqualTo(1);
        assertThat(data.path("autoReplies").asLong()).isZero();
        assertThat(data.path("delivered").isNull()).isTrue();
        assertThat(data.path("opened").isNull()).isTrue();
        assertThat(data.path("clicked").isNull()).isTrue();
        assertThat(data.path("replyRate").asDouble()).isEqualTo(150.0); // 3 ÷ 2
        assertThat(data.path("tracking").path("delivery").asBoolean()).isFalse();
        assertThat(data.path("definition").asText()).contains("attempted");
        assertThat(data.path("step").asText()).isEqualTo("day");

        // 按账号：两个账号都在；没有受理的账号 replyRate 为 null（空分母）。
        JsonNode byAccount = data.path("byAccount");
        assertThat(byAccount.size()).isEqualTo(2);
        JsonNode one = accountRowOf(byAccount, accountOne);
        JsonNode two = accountRowOf(byAccount, accountTwo);
        assertThat(one.path("sent").asLong()).isEqualTo(3);
        assertThat(one.path("accepted").asLong()).isEqualTo(2);
        assertThat(one.path("failed").asLong()).isEqualTo(1);
        assertThat(one.path("replies").asLong()).isEqualTo(2);
        assertThat(one.path("replyRate").asDouble()).isEqualTo(100.0);
        assertThat(two.path("sent").asLong()).isEqualTo(1);
        assertThat(two.path("accepted").asLong()).isZero();
        assertThat(two.path("replyRate").isNull()).isTrue();
        // 归属规则：账号行回复之和 ≤ 总回复（无法归属的 1 封只进总计）。
        assertThat(one.path("replies").asLong() + two.path("replies").asLong())
                .isLessThanOrEqualTo(data.path("replies").asLong());

        JsonNode template = data.path("byTemplate").get(0);
        assertThat(template.path("sent").asLong()).isEqualTo(4);
        assertThat(template.path("accepted").asLong()).isEqualTo(2);
        assertThat(template.path("replies").asLong()).isEqualTo(2);
        assertThat(template.path("replyRate").asDouble()).isEqualTo(100.0);

        // 固定数据 SQL 对账（sent / 抑制 / 入站）。
        Long sqlSent = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM email_send_jobs
                 WHERE owner_id = ? AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(data.path("sent").asLong()).isEqualTo(sqlSent);
        Long sqlUnsub = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM email_suppressions
                 WHERE owner_id = ? AND reason = 'UNSUBSCRIBED' AND removed_at IS NULL
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(data.path("unsubscribes").asLong()).isEqualTo(sqlUnsub);
        Long sqlReplies = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM email_inbox_messages WHERE owner_id = ? AND direction = 'INBOUND'
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(data.path("replies").asLong()).isEqualTo(sqlReplies);
    }

    @Test
    void emailPerformanceKeepsReplyRateNullWhenNothingAccepted() throws Exception {
        long company = seedCompany("Bounce Co", "DE", null, "NEW", "WEBSITE", false);
        long accountId = seedAccount("bounce@example.invalid");
        seedJob(accountId, company, null, "FAILED", OffsetDateTime.now(ZoneOffset.UTC));

        JsonNode data = data(getAnalytics("/api/v1/analytics/email-performance?days=7", login()));

        assertThat(data.path("accepted").asLong()).isZero();
        assertThat(data.path("replyRate").isNull()).isTrue();
        assertThat(data.has("replyRate")).isTrue();
        assertThat(data.path("byAccount").get(0).path("replyRate").isNull()).isTrue();
    }

    // ------------------------------------------------------------ 转化漏斗

    @Test
    void conversionFunnelReconcilesStagesOffFunnelAndEmptyRatios() throws Exception {
        long qualified = seedCompany("Qualified Co", "DE", "A", "QUALIFIED", "WEBSITE", false);
        long contacted = seedCompany("Contacted Co", "DE", "B", "NEW", "WEBSITE", false);
        long won = seedCompany("Won Co", "DE", null, "WON", "GOOGLE", false);
        seedCompany("Lost Co", "US", "C", "LOST", "WEBSITE", false);
        seedCompany("Nurture Co", "US", null, "NURTURE", "WEBSITE", false);
        long accountId = seedAccount("funnel@example.invalid");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        // Contacted Co 没有状态推进，靠一封受理邮件到达 Contacted 段。
        seedJob(accountId, contacted, null, "ACCEPTED", now.minusHours(2));
        seedInbox(qualified, "reply@example.invalid", now.minusHours(1));
        seedOpportunity(qualified, "RFQ deal", "RFQ_RECEIVED");
        assertThat(won).isPositive();

        JsonNode data = data(getAnalytics("/api/v1/analytics/conversion?days=all", login()));

        JsonNode stages = data.path("stages");
        assertThat(stages.size()).isEqualTo(8);
        assertThat(stages.get(0).path("label").asText()).isEqualTo("Leads");
        assertThat(stages.get(0).path("count").asLong()).isEqualTo(5); // 归档不收，LOST/NURTURE 仍在 cohort
        assertThat(stages.get(1).path("count").asLong()).isEqualTo(3); // QUALIFIED + CONTACTED(邮件) + WON
        assertThat(stages.get(3).path("count").asLong()).isEqualTo(2); // QUALIFIED + WON
        assertThat(stages.get(4).path("count").asLong()).isEqualTo(2); // QUALIFIED 的 RFQ + WON
        assertThat(stages.get(7).path("count").asLong()).isEqualTo(1);
        assertThat(stages.get(0).path("fromPrev").isNull()).isTrue();
        assertThat(stages.get(0).path("fromTop").isNull()).isTrue();
        assertThat(stages.get(1).path("fromPrev").asDouble()).isEqualTo(60.0); // 3 ÷ 5
        assertThat(stages.get(1).path("fromTop").asDouble()).isEqualTo(60.0);

        assertThat(data.path("off").size()).isEqualTo(3);
        assertThat(offCount(data.path("off"), "LOST")).isEqualTo(1);
        assertThat(offCount(data.path("off"), "NURTURE")).isEqualTo(1);
        assertThat(offCount(data.path("off"), "DO_NOT_CONTACT")).isZero();

        JsonNode grades = data.path("byGrade");
        assertThat(grades.size()).isEqualTo(5);
        assertThat(grades.get(0).path("grade").asText()).isEqualTo("A");
        assertThat(grades.get(0).path("leads").asLong()).isEqualTo(1);
        assertThat(grades.get(0).path("won").asLong()).isZero();
        JsonNode unknown = grades.get(4);
        assertThat(unknown.path("grade").asText()).isEqualTo("Unknown");
        assertThat(unknown.path("leads").asLong()).isEqualTo(2); // Won Co + Nurture Co
        assertThat(unknown.path("won").asLong()).isEqualTo(1);

        Long sqlLeads = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM companies WHERE owner_id = ? AND archived_at IS NULL
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(stages.get(0).path("count").asLong()).isEqualTo(sqlLeads);
        Long sqlWon = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM companies WHERE owner_id = ? AND archived_at IS NULL
                   AND lead_status = 'WON'
                """, (rs, rowNum) -> rs.getLong(1), ownerId);
        assertThat(stages.get(7).path("count").asLong()).isEqualTo(sqlWon);
    }

    @Test
    void conversionFunnelKeepsEmptyDenominatorsNull() throws Exception {
        seedCompany("Only New", "DE", null, "NEW", "WEBSITE", false);

        JsonNode stages = data(getAnalytics("/api/v1/analytics/conversion?days=all", login())).path("stages");

        assertThat(stages.get(0).path("count").asLong()).isEqualTo(1);
        assertThat(stages.get(1).path("count").asLong()).isZero();
        assertThat(stages.get(1).path("fromPrev").asDouble()).isZero(); // 0 ÷ 1 = 0%，不是空分母
        assertThat(stages.get(2).path("fromPrev").isNull()).isTrue(); // 上一段 0 → 空分母
        assertThat(stages.get(2).path("fromTop").asDouble()).isZero(); // 首段 1 → 0%
    }

    // ------------------------------------------------------------ 范围与校验

    @Test
    void analyticsAppliesPeriodFiltersAndRejectsInvalidParameters() throws Exception {
        seedCompany("Old Co", "DE", null, "NEW", "WEBSITE", false,
                OffsetDateTime.now(ZoneOffset.UTC).minusDays(30));
        seedCompany("New Co", "DE", null, "NEW", "WEBSITE", false);

        String token = login();
        JsonNode recent = data(getAnalytics("/api/v1/analytics/source-performance?days=7", token));
        assertThat(rowOf(recent.path("rows"), "WEBSITE").path("leads").asLong()).isEqualTo(1);

        String from = OffsetDateTime.now(ZoneOffset.UTC).minusDays(40).toLocalDate().toString();
        String to = OffsetDateTime.now(ZoneOffset.UTC).minusDays(20).toLocalDate().toString();
        JsonNode custom = data(getAnalytics(
                "/api/v1/analytics/source-performance?from=" + from + "&to=" + to, token));
        assertThat(rowOf(custom.path("rows"), "WEBSITE").path("leads").asLong()).isEqualTo(1);

        assertThat(problemKey(rawGet("/api/v1/analytics/conversion?days=5", token)))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(problemKey(rawGet(
                "/api/v1/analytics/conversion?from=2026-02-01&to=2026-01-01", token)))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(problemKey(rawGet("/api/v1/analytics/conversion?grade=X", token)))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(problemKey(rawGet("/api/v1/analytics/source-performance?source=NOPE", token)))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(problemKey(rawGet("/api/v1/analytics/conversion?from=2026-13-01", token)))
                .isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void analyticsRequiresAuthentication() throws Exception {
        for (String path : List.of("/api/v1/analytics/source-performance",
                "/api/v1/analytics/email-performance", "/api/v1/analytics/conversion",
                "/api/v1/analytics/metrics")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).isEqualTo(401);
        }
    }

    // ------------------------------------------------------------ 指标字典与下钻

    @Test
    void metricsDictionaryIsVersionedAndSharedByEveryReport() throws Exception {
        String token = login();
        JsonNode dictionary = data(getAnalytics("/api/v1/analytics/metrics", token));
        String version = dictionary.path("version").asText();
        assertThat(version).isNotBlank();
        assertThat(dictionary.path("timeZone").asText()).isNotBlank();
        assertThat(dictionary.path("entries").size()).isGreaterThanOrEqualTo(15);
        boolean hasDrilldown = false;
        for (JsonNode entry : dictionary.path("entries")) {
            assertThat(entry.path("key").asText()).isNotBlank();
            assertThat(entry.path("timeBoundary").asText()).isNotBlank();
            if (!entry.path("drilldown").asText().isBlank()) {
                hasDrilldown = true;
            }
        }
        assertThat(hasDrilldown).isTrue();

        assertThat(data(getAnalytics("/api/v1/analytics/source-performance?days=7", token))
                .path("metricsVersion").asText()).isEqualTo(version);
        assertThat(data(getAnalytics("/api/v1/analytics/email-performance?days=7", token))
                .path("metricsVersion").asText()).isEqualTo(version);
        assertThat(data(getAnalytics("/api/v1/analytics/conversion?days=7", token))
                .path("metricsVersion").asText()).isEqualTo(version);
    }

    @Test
    void sourceReportMatchesCompaniesDrilldownForAllWindow() throws Exception {
        seedCompany("D1", "DE", null, "NEW", "GOOGLE", false);
        seedCompany("D2", "DE", null, "NEW", "GOOGLE", false);
        seedCompany("D3", "DE", null, "NEW", "GOOGLE", true); // 归档：两边都不计
        String token = login();

        JsonNode report = data(getAnalytics("/api/v1/analytics/source-performance?days=all", token));
        long reportLeads = rowOf(report.path("rows"), "GOOGLE").path("leads").asLong();
        JsonNode list = data(getAnalytics(
                "/api/v1/companies?page=1&size=10&source=GOOGLE&archived=false", token));

        assertThat(reportLeads).isEqualTo(2);
        assertThat(list.path("total").asLong()).isEqualTo(reportLeads);
    }

    // ------------------------------------------------------------ Q-31 查询预算

    @Test
    void analyticsQueryBudgetIsFixedRegardlessOfRowCount() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long accountId = seedAccount("budget@example.invalid");
        long templateId = seedTemplate("Budget template");
        for (int scale : new int[] {1, 20, 100}) {
            jdbcTemplate.update("DELETE FROM email_send_jobs");
            jdbcTemplate.update("DELETE FROM email_inbox_messages");
            jdbcTemplate.update("DELETE FROM email_approvals");
            jdbcTemplate.update("DELETE FROM contacts");
            jdbcTemplate.update("DELETE FROM companies");
            for (int i = 0; i < scale; i++) {
                long companyId = seedCompany("Budget " + scale + "-" + i, "DE", "A", "CONTACTED",
                        "WEBSITE", false);
                seedJob(accountId, companyId, templateId, "ACCEPTED", now.minusMinutes(i + 1L));
                if (i % 2 == 0) {
                    seedInbox(companyId, "budget-reply-" + scale + "-" + i + "@example.invalid",
                            now.minusMinutes(i + 1L));
                }
            }

            AnalyticsService.Scope all = analyticsService.scope("all", null, null, null, null, null, null);
            int before = selectCount.get();
            analyticsService.sourcePerformance(ownerId, all);
            assertThat(selectCount.get() - before).isEqualTo(SOURCE_SELECTS);

            before = selectCount.get();
            analyticsService.emailPerformance(ownerId, all);
            assertThat(selectCount.get() - before).isEqualTo(EMAIL_SELECTS);

            before = selectCount.get();
            analyticsService.conversion(ownerId, all);
            assertThat(selectCount.get() - before).isEqualTo(CONVERSION_SELECTS);
        }
    }

    /** Q-31 的「查询计划」证据：关键口径 SQL 能在真实 PostgreSQL 上生成执行计划（输出到测试日志）。 */
    @Test
    void cohortQueriesExposeExecutablePlans() {
        seedCompany("Plan Co", "DE", null, "NEW", "WEBSITE", false);
        List<String> plans = jdbcTemplate.queryForList("""
                EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
                SELECT COUNT(*) FROM companies
                 WHERE owner_id = %d AND archived_at IS NULL AND created_at >= now() - interval '90 days'
                """.formatted(ownerId), String.class);
        assertThat(plans).isNotEmpty();
        System.out.println("[J23 EXPLAIN companies cohort] " + String.join(" | ", plans));
    }

    // ------------------------------------------------------------ helpers

    private MvcResult getAnalytics(String url, String token) throws Exception {
        return mockMvc.perform(get(url).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
    }

    /** 不做状态断言的原始请求（失败态用例先看 422 再取 errorKey）。 */
    private MvcResult rawGet(String url, String token) throws Exception {
        return mockMvc.perform(get(url).header("Authorization", "Bearer " + token)).andReturn();
    }

    private String problemKey(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        return json(result).path("details").path("errorKey").asText();
    }

    private JsonNode data(MvcResult result) throws Exception {
        return json(result).path("data");
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static JsonNode rowOf(JsonNode rows, String source) {
        for (JsonNode row : rows) {
            if (source.equals(row.path("source").asText())) {
                return row;
            }
        }
        throw new AssertionError("source row not found: " + source);
    }

    private static JsonNode accountRowOf(JsonNode rows, long accountId) {
        for (JsonNode row : rows) {
            if (row.path("id").asLong() == accountId) {
                return row;
            }
        }
        throw new AssertionError("account row not found: " + accountId);
    }

    private static long offCount(JsonNode off, String status) {
        for (JsonNode row : off) {
            if (status.equals(row.path("status").asText())) {
                return row.path("count").asLong();
            }
        }
        return -1;
    }

    private long companyByName(String name) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM companies WHERE owner_id = ? AND company_name = ?",
                Long.class, ownerId, name);
    }

    private long seedOwner() {
        List<Long> existing = jdbcTemplate.queryForList(
                "SELECT owner_id FROM users WHERE normalized_email = ?", Long.class, OWNER_EMAIL);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(OWNER_EMAIL);
        account.setNormalizedEmail(OWNER_EMAIL);
        account.setDisplayName("owner-analytics");
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        return id;
    }

    private long seedCompany(String name, String country, String grade, String status,
                             String source, boolean archived) {
        return seedCompany(name, country, grade, status, source, archived, OffsetDateTime.now(ZoneOffset.UTC));
    }

    private long seedCompany(String name, String country, String grade, String status,
                             String source, boolean archived, OffsetDateTime createdAt) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(ownerId);
        company.setCompanyName(name);
        company.setDomain(name.toLowerCase().replace(' ', '-') + "-" + IdWorker.getId() + ".example");
        company.setCountryCode(country);
        company.setCountryName(country);
        company.setLeadGrade(grade);
        company.setLeadStatus(status);
        company.setSource(source);
        company.setState(archived ? "archived" : "active");
        company.setVersion(0L);
        company.setCreatedAt(createdAt);
        company.setUpdatedAt(createdAt);
        if (archived) {
            company.setArchivedAt(createdAt);
        }
        companyMapper.insert(company);
        return company.getId();
    }

    private long seedContact(long companyId) {
        long contactId = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO contacts (id, owner_id, company_id, full_name, email, source,
                                      version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'WEBSITE', 0, ?, ?)
                """, contactId, ownerId, companyId, "Seed Contact " + contactId,
                contactId + "@example.invalid", now(), now());
        return contactId;
    }

    private long seedAccount(String address) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_accounts (id, owner_id, account_name, email_address, auth_type,
                                            smtp_host, smtp_port, smtp_security, smtp_username,
                                            daily_limit, enabled, sent_today, queued, smtp_status,
                                            imap_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'App password', 'smtp.example.invalid', 587, 'STARTTLS',
                        ?, 50, TRUE, 0, 0, 'NOT_TESTED', 'NOT_TESTED', ?, ?)
                """, id, ownerId, "analytics-account-" + id, address, address, now(), now());
        return id;
    }

    private long seedTemplate(String name) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_templates (id, owner_id, template_name, subject, body,
                                             created_at, updated_at)
                VALUES (?, ?, ?, 'Subject', 'Body', ?, ?)
                """, id, ownerId, name, now(), now());
        return id;
    }

    private long seedJob(long accountId, long companyId, Long templateId, String status,
                         OffsetDateTime createdAt) {
        return seedJobWithAccount(accountId, companyId, templateId, status, createdAt,
                "ACCEPTED".equals(status) ? createdAt : null);
    }

    private long seedJobWithAccount(long accountId, long companyId, Long templateId, String status,
                                    OffsetDateTime createdAt, OffsetDateTime sentAt) {
        long contactId = seedContact(companyId);
        long approvalId = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_approvals (id, owner_id, approver_id, fingerprint, snapshot,
                                             expires_at, created_at)
                VALUES (?, ?, ?, ?, '{}'::jsonb, ?, ?)
                """, approvalId, ownerId, ownerId, SEED_FINGERPRINT, now(), now());
        long jobId = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_send_jobs (id, owner_id, account_id, company_id, contact_id, to_email,
                                             subject, body, approval_id, fingerprint, idempotency_key,
                                             status, created_at, template_id, sent_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Seed subject', 'Seed body', ?, ?, ?, ?, ?, ?, ?)
                """, jobId, ownerId, accountId, companyId, contactId,
                companyId + "@example.invalid", approvalId, SEED_FINGERPRINT,
                "seed-" + jobId, status, createdAt, templateId, sentAt);
        return jobId;
    }

    private void seedInbox(long companyId, String fromEmail, OffsetDateTime receivedAt) {
        jdbcTemplate.update("""
                INSERT INTO email_inbox_messages (id, owner_id, company_id, message_id, from_email,
                                                  subject, received_at, status, direction)
                VALUES (?, ?, ?, ?, ?, 'Re: seed', ?, 'UNHANDLED', 'INBOUND')
                """, IdWorker.getId(), ownerId, companyId, "msg-" + IdWorker.getId(),
                fromEmail, receivedAt);
    }

    private void seedSuppression(String email, String reason, OffsetDateTime createdAt,
                                 OffsetDateTime removedAt) {
        jdbcTemplate.update("""
                INSERT INTO email_suppressions (id, owner_id, email, reason, created_at, removed_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, IdWorker.getId(), ownerId, email, reason, createdAt, removedAt);
    }

    private long seedOpportunity(long companyId, String name, String stage) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO opportunities (id, owner_id, code, company_id, name, currency, stage,
                                           created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'USD', ?, ?, ?)
                """, id, ownerId, "OPP-" + id, companyId, name, stage, now(), now());
        return id;
    }

    private void seedSource(String name, String type, String provider, String lastTestResult) {
        jdbcTemplate.update("""
                INSERT INTO lead_sources (id, owner_id, name, type, provider, enabled,
                                          last_test_result, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, TRUE, ?, ?, ?)
                """, IdWorker.getId(), ownerId, name, type, provider, lastTestResult, now(), now());
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + OWNER_EMAIL + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andReturn();
        return json(result).path("data").path("accessToken").asText();
    }

    /** 注册 SELECT 计数拦截器（MyBatis-Plus 会把所有 {@link Interceptor} Bean 装入 SqlSessionFactory）。 */
    @org.springframework.boot.test.context.TestConfiguration
    static class SelectCounterConfig {

        @org.springframework.context.annotation.Bean
        Interceptor selectCounterInterceptor() {
            return new SelectCountingInterceptor();
        }
    }

    @Intercepts({
            @Signature(type = StatementHandler.class, method = "prepare",
                    args = {java.sql.Connection.class, Integer.class})
    })
    static final class SelectCountingInterceptor implements Interceptor {

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            try {
                MetaObject metaObject = SystemMetaObject.forObject(invocation.getTarget());
                Object sqlObject = metaObject.getValue("delegate.boundSql.sql");
                if (sqlObject instanceof String sql) {
                    String head = sql.trim().toUpperCase();
                    // CTE（WITH …）也是读查询：Analytics 的聚合 SQL 全部以 WITH 开头。
                    if (head.startsWith("SELECT") || head.startsWith("WITH")) {
                        selectCount.incrementAndGet();
                    }
                }
            } catch (RuntimeException ignored) {
                // 无法读取 SQL 的语句不参与计数。
            }
            return invocation.proceed();
        }

        @Override
        public Object plugin(Object target) {
            return Plugin.wrap(target, this);
        }

        @Override
        public void setProperties(Properties properties) {
            // no-op
        }
    }
}
