package com.pcb.leadintelligence.analytics;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.analytics.dto.DashboardDtos;
import com.pcb.leadintelligence.analytics.service.DashboardService;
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
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J08 Dashboard 端点的端到端证据（真实 PostgreSQL，MockMvc 走完整安全过滤器链）。
 *
 * <p>覆盖契约 §4.4 D1～D10：overview 的冻结口径（未接入指标 0/null、definitions 说明）、
 * days 白名单（7/30/90，其它 422）、趋势按天补齐、country/grade/source 分组与排序、
 * 漏斗累计与 excluded、empty-shell 端点、活动流与通知，以及 Q-31 的查询预算
 * （overview 恒 2 条业务 SELECT，与行数无关）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(DashboardEndpointIntegrationTest.SelectCounterConfig.class)
class DashboardEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j08_dashboard_" + System.nanoTime();

    private static final String OWNER_EMAIL = "owner-dashboard@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    /** overview 的业务 SELECT 数（公司计数 + 联系人计数），与行数无关。 */
    private static final int OVERVIEW_SELECTS = 4; // Q-31：companies + contacts + emails + inbox，恒 4 条 SELECT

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
    private DashboardService dashboardService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        // email_send_jobs / email_inbox_messages 先删（引用 contacts），再删 contacts。
        jdbcTemplate.update("DELETE FROM email_send_jobs");
        jdbcTemplate.update("DELETE FROM email_inbox_messages");
        companySourceMapper.delete(null);
        contactMapper.delete(null);
        auditEventMapper.delete(null);
        companyMapper.delete(null);
        // users → owner_accounts 级联；先清 auth_sessions 再清 users，避免唯一键冲突。
        jdbcTemplate.update("DELETE FROM auth_sessions");
        jdbcTemplate.update("DELETE FROM users");
        selectCount.set(0);
        seedOwner();
    }

    // ------------------------------------------------------------ D1 overview

    @Test
    void overviewOnEmptyDatasetReturnsFrozenNulls() throws Exception {
        String token = login();
        MvcResult result = getDashboard("/api/v1/dashboard/overview?days=7", token);
        JsonNode data = data(result);

        assertThat(data.path("days").asInt()).isEqualTo(7);
        assertThat(data.path("totalCompanies").asLong()).isZero();
        assertThat(data.path("totalContacts").asLong()).isZero();
        assertThat(data.path("newLeads").asLong()).isZero();
        assertThat(data.path("qualifiedLeads").asLong()).isZero();
        assertThat(data.path("activeOpportunities").asInt()).isZero();
        assertThat(data.path("emailsSent").asInt()).isZero();
        assertThat(data.path("emailsAccepted").asInt()).isZero();
        assertThat(data.path("emailsFailed").asInt()).isZero();
        assertThat(data.has("emailsDelivered")).isTrue();
        assertThat(data.path("emailsDelivered").isNull()).isTrue();
        assertThat(data.path("deliveryEventsReliable").asBoolean()).isFalse();
        assertThat(data.path("emailsReplied").asLong()).isZero();
        assertThat(data.path("pendingReplies").asLong()).isZero();
        // 基数为 0 时环比必须是 null，禁止编造。
        assertThat(data.path("totalCompaniesDelta").isNull()).isTrue();
        assertThat(data.path("newLeadsDelta").isNull()).isTrue();
        assertThat(data.path("definitions").isObject()).isTrue();
        assertThat(data.path("definitions").size()).isGreaterThan(0);
    }

    @Test
    void overviewCountsCompaniesContactsAndQualifiedLeads() throws Exception {
        long ownerId = seedOwner();
        seedCompany(ownerId, "Alpha", "DE", "A", "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);
        seedCompany(ownerId, "Beta", "US", null, "QUALIFIED", OffsetDateTime.now(ZoneOffset.UTC), false);
        seedCompany(ownerId, "Gamma", "DE", "B", "WON", OffsetDateTime.now(ZoneOffset.UTC).minusDays(40), true);
        createContact(ownerId, "Alpha");

        String token = login();
        JsonNode data = data(getDashboard("/api/v1/dashboard/overview?days=30", token));

        assertThat(data.path("totalCompanies").asLong()).isEqualTo(2);
        assertThat(data.path("totalContacts").asLong()).isEqualTo(1);
        assertThat(data.path("newLeads").asLong()).isEqualTo(2);
        assertThat(data.path("qualifiedLeads").asLong()).isEqualTo(1);
        assertThat(data.path("totalCompaniesDelta").isNull()).isTrue();
    }

    @Test
    void overviewRejectsDaysOutsideTheFrozenWindow() throws Exception {
        String token = login();
        MvcResult result = mockMvc.perform(get("/api/v1/dashboard/overview?days=5")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(result).path("details").path("errorKey").asText()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void overviewAcceptsEveryFrozenWindowDay() throws Exception {
        String token = login();
        for (String days : new String[] {"7", "30", "90"}) {
            assertThat(getDashboard("/api/v1/dashboard/overview?days=" + days, token).getResponse().getStatus()).isEqualTo(200);
        }
    }

    // ------------------------------------------------------------ D2 leads-trend

    @Test
    void leadsTrendFillsEveryDayOfTheWindow() throws Exception {
        long ownerId = seedOwner();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedCompany(ownerId, "Today Co", "DE", null, "NEW", now, false);
        seedCompany(ownerId, "TwoDaysAgo Co", "DE", null, "NEW", now.minusDays(2), false);
        seedCompany(ownerId, "Outside Co", "DE", null, "NEW", now.minusDays(10), false);

        JsonNode data = data(getDashboard("/api/v1/dashboard/leads-trend?days=7", login()));

        assertThat(data.path("days").asInt()).isEqualTo(7);
        assertThat(data.path("points").size()).isEqualTo(7);
        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("points").get(0).path("date").asText()).matches("\\d{4}-\\d{2}-\\d{2}");
    }

    // ------------------------------------------------------------ D3/D4/D5

    @Test
    void countryStatsGroupsByCountryDescending() throws Exception {
        long ownerId = seedOwner();
        seedCompany(ownerId, "A1", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);
        seedCompany(ownerId, "A2", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);
        seedCompany(ownerId, "B1", "US", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);

        JsonNode data = data(getDashboard("/api/v1/dashboard/country-stats", login()));

        assertThat(data.path("total").asLong()).isEqualTo(3);
        assertThat(data.path("items").get(0).path("countryCode").asText()).isEqualTo("DE");
        assertThat(data.path("items").get(0).path("count").asLong()).isEqualTo(2);
        assertThat(data.path("items").get(1).path("countryCode").asText()).isEqualTo("US");
    }

    @Test
    void gradeStatsOrdersAtoDWithUnknownLast() throws Exception {
        long ownerId = seedOwner();
        seedCompany(ownerId, "G1", "DE", "A", "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);
        seedCompany(ownerId, "G2", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false);

        JsonNode data = data(getDashboard("/api/v1/dashboard/grade-stats", login()));

        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("items").size()).isEqualTo(5);
        assertThat(data.path("items").get(0).path("grade").asText()).isEqualTo("A");
        assertThat(data.path("items").get(4).path("grade").asText()).isEqualTo("UNKNOWN");
        assertThat(data.path("items").get(4).path("count").asLong()).isEqualTo(1);
    }

    @Test
    void sourceStatsAttributesSpecSourcesAndFoldsOthers() throws Exception {
        long ownerId = seedOwner();
        seedCompany(ownerId, "S1", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false, "GOOGLE");
        seedCompany(ownerId, "S2", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false, "WEBSITE");
        seedCompany(ownerId, "S3", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false, "CSV_IMPORT");
        seedCompany(ownerId, "S4", "DE", null, "NEW", OffsetDateTime.now(ZoneOffset.UTC), false, null);

        JsonNode data = data(getDashboard("/api/v1/dashboard/source-stats", login()));

        assertThat(data.path("total").asLong()).isEqualTo(4);
        assertThat(data.path("items").size()).isEqualTo(7);
        assertThat(data.path("items").get(6).path("source").asText()).isEqualTo("OTHER");
        assertThat(data.path("items").get(6).path("count").asLong()).isEqualTo(2);
        assertThat(data.path("attribution").asText()).isNotBlank();
    }

    // ------------------------------------------------------------ D6 conversion

    @Test
    void conversionFunnelIsCumulativeAndExcludesOffPathStatuses() throws Exception {
        long ownerId = seedOwner();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedCompany(ownerId, "F1", "DE", null, "NEW", now, false);
        seedCompany(ownerId, "F2", "DE", null, "CONTACTED", now, false);
        seedCompany(ownerId, "F3", "DE", null, "QUALIFIED", now, false);
        seedCompany(ownerId, "F4", "DE", null, "WON", now, false);
        seedCompany(ownerId, "F5", "DE", null, "LOST", now, false);

        JsonNode data = data(getDashboard("/api/v1/dashboard/conversion", login()));

        assertThat(data.path("stages").size()).isEqualTo(8);
        assertThat(data.path("stages").get(0).path("label").asText()).isEqualTo("New Lead");
        assertThat(data.path("stages").get(0).path("count").asLong()).isEqualTo(4);
        assertThat(data.path("stages").get(1).path("count").asLong()).isEqualTo(3);
        assertThat(data.path("stages").get(3).path("count").asLong()).isEqualTo(2);
        assertThat(data.path("stages").get(7).path("count").asLong()).isEqualTo(1);
        assertThat(data.path("excluded").asLong()).isEqualTo(1);
        assertThat(data.path("mapping").asText()).isNotBlank();
        assertThat(data.path("cohort").asText()).isNotBlank();
    }

    // ------------------------------------------------------------ D7/D8/D10

    @Test
    void followupStatsReturnsEmptyBucketsWithoutTasks() throws Exception {
        JsonNode data = data(getDashboard("/api/v1/dashboard/followup-stats", login()));
        assertThat(data.path("today").isArray()).isTrue();
        assertThat(data.path("overdue").isArray()).isTrue();
        assertThat(data.path("next7").isArray()).isTrue();
        assertThat(data.path("counts").path("today").asLong()).isZero();
        assertThat(data.path("counts").path("overdue").asLong()).isZero();
        assertThat(data.path("counts").path("next7").asLong()).isZero();
    }

    @Test
    void pendingRepliesCountZeroWithoutInbox() throws Exception {
        assertThat(data(getDashboard("/api/v1/dashboard/pending-replies", login())).path("count").asLong()).isZero();
    }

    @Test
    void notificationsEmptyWhenNothingPending() throws Exception {
        assertThat(json(mockMvc.perform(get("/api/v1/notifications")
                .header("Authorization", "Bearer " + login()))
                .andExpect(status().isOk()).andReturn()).path("data").size()).isZero();
    }

    // ------------------------------------------------------------ D9 activities

    @Test
    void activitiesReflectCompanyCreation() throws Exception {
        String token = login();
        createCompany(token, "https://activity.example", "Activity Co");

        JsonNode data = data(getDashboard("/api/v1/activities", token));

        assertThat(data.size()).isEqualTo(1);
        assertThat(data.get(0).path("type").asText()).isEqualTo("company");
        assertThat(data.get(0).path("text").asText()).contains("Activity Co");
        assertThat(data.get(0).path("at").asLong()).isGreaterThan(0);
        assertThat(data.get(0).path("route").asText()).contains("/crm/companies/");
    }

    @Test
    void dashboardRequiresAuthentication() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/dashboard/overview")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------ Q-31 query budget

    @Test
    void overviewUsesFixedQueryBudgetRegardlessOfRowCount() {
        long ownerId = seedOwner();
        for (int scale : new int[] {1, 20, 100}) {
            companyMapper.delete(null);
            for (int i = 0; i < scale; i++) {
                seedCompany(ownerId, "Scale " + scale + "-" + i, "DE", null, "NEW",
                        OffsetDateTime.now(ZoneOffset.UTC), false);
            }
            // Q-31 量的是 overview 自身的查询预算，直接调 Service 层，
            // 排除认证过滤器等框架开销。
            int before = selectCount.get();
            DashboardDtos.Overview overview = dashboardService.overview(ownerId, 30);
            int selects = selectCount.get() - before;
            assertThat(overview.totalCompanies()).isEqualTo(scale);
            assertThat(selects).isEqualTo(OVERVIEW_SELECTS);
        }
    }

    // ------------------------------------------------------------ J17 real metrics

    @Test
    void overviewCountsEmailMetricsFromSendJobsAndInbox() throws Exception {
        long ownerId = seedOwner();
        long companyId = seedCompanyId(ownerId, "Mail Co", "DE", "A", "CONTACTED",
                OffsetDateTime.now(ZoneOffset.UTC), false);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedSendJob(ownerId, companyId, "ACCEPTED", now);
        seedSendJob(ownerId, companyId, "FAILED", now);
        seedSendJob(ownerId, companyId, "UNKNOWN", now);
        seedSendJob(ownerId, companyId, "QUEUED", now); // not attempted — excluded
        seedInbox(ownerId, "in-window-unhandled@example.invalid", "UNHANDLED", now);
        seedInbox(ownerId, "in-window-handled@example.invalid", "HANDLED", now);
        seedInbox(ownerId, "old-unhandled@example.invalid", "UNHANDLED",
                now.minusDays(10)); // outside window, still pending

        String token = login();
        JsonNode data = data(getDashboard("/api/v1/dashboard/overview?days=7", token));
        assertThat(data.path("emailsSent").asInt()).isEqualTo(3);
        assertThat(data.path("emailsSentDelta").isNull()).isTrue(); // prev window empty
        assertThat(data.path("emailsAccepted").asInt()).isEqualTo(1);
        assertThat(data.path("emailsFailed").asInt()).isEqualTo(2); // FAILED + UNKNOWN
        assertThat(data.path("emailsReplied").asInt()).isEqualTo(2); // received in window
        assertThat(data.path("pendingReplies").asInt()).isEqualTo(2); // snapshot
        assertThat(data.path("definitions").has("emailsSent")).isTrue();
        assertThat(data.path("definitions").has("pendingReplies")).isTrue();

        // 固定数据 SQL 对账：sent 口径 = 已尝试投递（ACCEPTED/FAILED/UNKNOWN）。
        Integer sqlSent = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM email_send_jobs
                 WHERE owner_id = ? AND status IN ('ACCEPTED', 'FAILED', 'UNKNOWN')
                   AND created_at >= now() - interval '7 days'
                """, Integer.class, ownerId);
        assertThat(data.path("emailsSent").asInt()).isEqualTo(sqlSent);
    }

    @Test
    void followupStatsBucketsTasksAndReconcilesWithSql() throws Exception {
        long ownerId = seedOwner();
        long companyId = seedCompanyId(ownerId, "Followup Co", "DE", "B", "NEW",
                OffsetDateTime.now(ZoneOffset.UTC), false);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime today0 = now.toLocalDate().atStartOfDay(ZoneOffset.UTC).toOffsetDateTime();
        seedFollowupTask(ownerId, companyId, "open", today0.plusHours(10)); // today
        seedFollowupTask(ownerId, companyId, "open", today0.minusDays(2)); // overdue
        seedFollowupTask(ownerId, companyId, "open", today0.plusDays(3)); // next7
        seedFollowupTask(ownerId, companyId, "paused", today0.plusDays(5)); // next7
        seedFollowupTask(ownerId, companyId, "open", today0.plusDays(10)); // outside next7
        seedFollowupTask(ownerId, companyId, "completed", today0.minusDays(1)); // excluded

        String token = login();
        JsonNode data = data(getDashboard("/api/v1/dashboard/followup-stats", token));
        assertThat(data.path("counts").path("today").asInt()).isEqualTo(1);
        assertThat(data.path("counts").path("overdue").asInt()).isEqualTo(1);
        assertThat(data.path("counts").path("next7").asInt()).isEqualTo(2);
        assertThat(data.path("today").get(0).path("companyName").asText()).isEqualTo("Followup Co");
        assertThat(data.path("today").get(0).path("dueAt").asLong()).isGreaterThan(0L);
        assertThat(data.path("today").get(0).path("type").asText()).isEqualTo("EMAIL");
        assertThat(data.path("overdue").get(0).path("grade").asText()).isEqualTo("B");

        // 固定数据 SQL 对账：today 桶 = open/paused 且 [today0, today0+1d)。
        Integer sqlToday = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM followup_tasks
                 WHERE owner_id = ? AND state IN ('open', 'paused')
                   AND due_at >= ? AND due_at < ?
                """, Integer.class, ownerId, today0, today0.plusDays(1));
        assertThat(data.path("counts").path("today").asInt()).isEqualTo(sqlToday);
    }

    @Test
    void pendingRepliesEndpointReconcilesWithUnhandledSnapshot() throws Exception {
        long ownerId = seedOwner();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedInbox(ownerId, "one@example.invalid", "UNHANDLED", now);
        seedInbox(ownerId, "two@example.invalid", "HANDLED", now);

        String token = login();
        JsonNode data = data(mockMvc.perform(get("/api/v1/dashboard/pending-replies")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn());
        assertThat(data.path("count").asInt()).isEqualTo(1);

        Integer sql = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_inbox_messages WHERE owner_id = ? AND status = 'UNHANDLED'",
                Integer.class, ownerId);
        assertThat(data.path("count").asInt()).isEqualTo(sql);
    }

    @Test
    void activitiesMergeCompanyEmailAndReplyEvents() throws Exception {
        long ownerId = seedOwner();
        String token = login();
        createCompany(token, "https://act.example", "Activity Co"); // company.created audit
        long companyId = jdbcTemplate.queryForObject(
                "SELECT id FROM companies WHERE owner_id = ? AND company_name = 'Activity Co'",
                Long.class, ownerId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedSendJob(ownerId, companyId, "ACCEPTED", now);
        seedInbox(ownerId, "reply@example.invalid", "UNHANDLED", now);

        JsonNode data = json(mockMvc.perform(get("/api/v1/activities")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(data.isArray()).isTrue();
        List<String> types = new java.util.ArrayList<>();
        data.forEach(node -> types.add(node.path("type").asText()));
        assertThat(types).contains("company", "email", "reply");
        for (int i = 1; i < data.size(); i++) {
            assertThat(data.get(i - 1).path("at").asLong() >= data.get(i).path("at").asLong())
                    .isTrue(); // 按时间倒序
        }
        assertThat(data.size()).isLessThanOrEqualTo(8);
    }

    @Test
    void notificationsSurfacePendingRepliesAndOverdueFollowups() throws Exception {
        long ownerId = seedOwner();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedInbox(ownerId, "pending@example.invalid", "UNHANDLED", now);
        long companyId = seedCompanyId(ownerId, "Overdue Co", "DE", "C", "NEW",
                OffsetDateTime.now(ZoneOffset.UTC), false);
        OffsetDateTime today0 = now.toLocalDate().atStartOfDay(ZoneOffset.UTC).toOffsetDateTime();
        seedFollowupTask(ownerId, companyId, "open", today0.minusDays(1)); // overdue

        String token = login();
        JsonNode data = json(mockMvc.perform(get("/api/v1/notifications")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        List<String> kinds = new java.util.ArrayList<>();
        data.forEach(node -> kinds.add(node.path("kind").asText()));
        assertThat(kinds).contains("PENDING_REPLIES", "OVERDUE_FOLLOWUPS");
        data.forEach(node -> assertThat(node.path("route").asText()).isNotBlank());

        // 无待办时返回空数组。
        seedOwnerOf("owner-dashboard-clean@example.invalid");
        JsonNode empty = json(mockMvc.perform(get("/api/v1/notifications")
                .header("Authorization", "Bearer " + loginFor("owner-dashboard-clean@example.invalid")))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(empty.isArray()).isTrue();
        assertThat(empty.size()).isEqualTo(0);
    }

    @Test
    void overviewKeepsFixedQueryBudgetWithEmailMetrics() {
        long ownerId = seedOwner();
        long companyId = seedCompanyId(ownerId, "Budget Co", "DE", "A", "NEW",
                OffsetDateTime.now(ZoneOffset.UTC), false);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        seedSendJob(ownerId, companyId, "ACCEPTED", now);
        seedInbox(ownerId, "budget@example.invalid", "UNHANDLED", now);

        int before = selectCount.get();
        dashboardService.overview(ownerId, 7);
        // Q-31：companies + contacts + emails + inbox，恒 4 条业务 SELECT，与行数无关。
        assertThat(selectCount.get() - before).isEqualTo(4);
    }

    @Test
    void feedEndpointsRequireAuthentication() throws Exception {
        assertThat(mockMvc.perform(get("/api/v1/activities"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(get("/api/v1/notifications"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------ helpers

    private MvcResult getDashboard(String url, String token) throws Exception {
        return mockMvc.perform(get(url).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
    }

    private JsonNode data(MvcResult result) throws Exception {
        return json(result).path("data");
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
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
        account.setDisplayName("owner-dashboard");
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        return id;
    }

    private long seedCompanyId(long ownerId, String name, String country, String grade,
                               String status, OffsetDateTime createdAt, boolean archived) {
        return seedCompany(ownerId, name, country, grade, status, createdAt, archived, "WEBSITE");
    }

    private void seedCompany(long ownerId, String name, String country, String grade,
                             String status, OffsetDateTime createdAt, boolean archived) {
        seedCompany(ownerId, name, country, grade, status, createdAt, archived, "WEBSITE");
    }

    private long seedCompany(long ownerId, String name, String country, String grade,
                             String status, OffsetDateTime createdAt, boolean archived,
                             String source) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(ownerId);
        company.setCompanyName(name);
        company.setDomain(name.toLowerCase().replace(' ', '-') + ".example");
        company.setCountryCode(country);
        company.setCountryName(country);
        company.setLeadGrade(grade);
        company.setLeadStatus(status);
        company.setSource(source);
        company.setState("active");
        company.setVersion(0L);
        company.setCreatedAt(createdAt);
        company.setUpdatedAt(createdAt);
        if (archived) {
            company.setArchivedAt(createdAt);
        }
        companyMapper.insert(company);
        return company.getId();
    }

    private static final String SEED_FINGERPRINT =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private long seedSendJob(long ownerId, long companyId, String status, OffsetDateTime createdAt) {
        long accountId = seedEmailAccount(ownerId, "dashboard-send@example.invalid");
        long approvalId = seedEmailApproval(ownerId);
        long contactId = seedContactIdFor(ownerId, companyId);
        jdbcTemplate.update("""
                INSERT INTO email_send_jobs (id, owner_id, account_id, company_id, contact_id, to_email,
                                             subject, body, approval_id, fingerprint, idempotency_key,
                                             status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Seed subject', 'Seed body', ?, ?, ?, ?, ?)
                """, IdWorker.getId(), ownerId, accountId, companyId, contactId,
                companyId + "@example.invalid", approvalId, SEED_FINGERPRINT,
                "seed-" + IdWorker.getId(), status, createdAt);
        return contactId;
    }

    private long seedEmailAccount(long ownerId, String address) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_accounts (id, owner_id, account_name, email_address, auth_type,
                                            smtp_host, smtp_port, smtp_security, smtp_username,
                                            daily_limit, enabled, sent_today, queued, smtp_status,
                                            imap_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'App password', 'smtp.example.invalid', 587, 'STARTTLS',
                        ?, 50, TRUE, 0, 0, 'NOT_TESTED', 'NOT_TESTED', ?, ?)
                """, id, ownerId, "dashboard-account-" + id, address, address, createdAt(), createdAt());
        return id;
    }

    private long seedEmailApproval(long ownerId) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_approvals (id, owner_id, approver_id, fingerprint,
                                             snapshot, expires_at, created_at)
                VALUES (?, ?, ?, ?, '{}'::jsonb, ?, ?)
                """, id, ownerId, ownerId, SEED_FINGERPRINT, createdAt(), createdAt());
        return id;
    }

    private long seedContactIdFor(long ownerId, long companyId) {
        long contactId = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO contacts (id, owner_id, company_id, full_name, email, source,
                                      version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'WEBSITE', 0, ?, ?)
                """, contactId, ownerId, companyId, "Seed Contact " + contactId,
                contactId + "@example.invalid", createdAt(), createdAt());
        return contactId;
    }

    private void seedInbox(long ownerId, String fromEmail, String status, OffsetDateTime receivedAt) {
        jdbcTemplate.update("""
                INSERT INTO email_inbox_messages (id, owner_id, message_id, from_email,
                                                  subject, received_at, status)
                VALUES (?, ?, ?, ?, 'Re: seed', ?, ?)
                """, IdWorker.getId(), ownerId, fromEmail.toLowerCase(), fromEmail,
                receivedAt, status);
    }

    private void seedFollowupTask(long ownerId, long companyId, String state, OffsetDateTime dueAt) {
        jdbcTemplate.update("""
                INSERT INTO followup_tasks (id, owner_id, company_id, kind, due_at, state, note,
                                            version, created_at, updated_at)
                VALUES (?, ?, ?, 'EMAIL', ?, ?, NULL, 0, ?, ?)
                """, IdWorker.getId(), ownerId, companyId, dueAt, state, createdAt(), createdAt());
    }

    private long seedOwnerOf(String email) {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(email);
        account.setNormalizedEmail(email);
        account.setDisplayName("owner-dashboard-" + email.hashCode());
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(createdAt());
        account.setUpdatedAt(createdAt());
        accountMapper.insert(account);
        return id;
    }

    private OffsetDateTime createdAt() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private void createContact(long ownerId, String companyName) throws Exception {
        // 联系人经真实端点创建，顺便验证 M1 联系人写入链路。
        String token = login();
        JsonNode first = data(getDashboard("/api/v1/companies?page=1&size=10&keyword=" + companyName, token))
                .path("records").get(0);
        mockMvc.perform(post("/api/v1/contacts")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":\"" + first.path("id").asText()
                                + "\",\"fullName\":\"Contact Person\",\"email\":\"contact@"
                                + companyName.toLowerCase().replace(' ', '-') + ".example\",\"source\":\"WEBSITE\"}"))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private String login() throws Exception {
        return loginFor(OWNER_EMAIL);
    }

    private String loginFor(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andReturn();
        return json(result).path("data").path("accessToken").asText();
    }

    private void createCompany(String token, String website, String name) throws Exception {
        mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyName\":\"" + name + "\",\"website\":\"" + website
                                + "\",\"countryCode\":\"DE\",\"sourceNote\":\"manual\"}"))
                .andExpect(status().isCreated())
                .andReturn();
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
                if (sqlObject instanceof String sql && sql.trim().toUpperCase().startsWith("SELECT")) {
                    selectCount.incrementAndGet();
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
