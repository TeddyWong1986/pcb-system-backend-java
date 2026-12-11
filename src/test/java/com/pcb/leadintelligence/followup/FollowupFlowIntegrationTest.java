package com.pcb.leadintelligence.followup;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.followup.service.FollowupService;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J16 跟进规则 / 任务日历 / 活动历史集成证据（真实 PostgreSQL）。
 *
 * <p>覆盖 J16 完成标准：
 * <ul>
 *   <li>F7：完成 EMAIL 任务后按规则序列生成下一步，重复完成只生成一个下一任务（幂等）；</li>
 *   <li>F4：逾期任务恢复挪回今天 10:00；阻断（公司归档等）时 409 带 blockers；</li>
 *   <li>停止矩阵：抑制创建后自动停止该公司/联系人未终结任务并留痕 auto_stopped；</li>
 *   <li>时区：Owner 时区决定今日/逾期边界（America/Los_Angeles vs Asia/Shanghai）；</li>
 *   <li>日历/批量/历史端点契约（/followup-history 别名、event 大写、counts 卡）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class FollowupFlowIntegrationTest {

    private static final String DB_NAME = "pcb_j16_followup_" + System.nanoTime();

    private static final String OWNER_A_EMAIL = "followup-a@example.invalid";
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
    private FollowupService followupService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("DELETE FROM followup_task_history");
        jdbcTemplate.execute("DELETE FROM followup_rule_history");
        jdbcTemplate.execute("DELETE FROM followup_tasks");
        jdbcTemplate.execute("DELETE FROM followup_rules");
        jdbcTemplate.execute("DELETE FROM email_suppressions");
        jdbcTemplate.execute("DELETE FROM email_inbox_messages");
        jdbcTemplate.execute("DELETE FROM email_send_jobs");
        jdbcTemplate.execute("DELETE FROM email_approvals");
        jdbcTemplate.execute("DELETE FROM email_previews");
        jdbcTemplate.execute("DELETE FROM email_campaign_targets");
        jdbcTemplate.execute("DELETE FROM email_campaigns");
        jdbcTemplate.execute("DELETE FROM email_template_versions");
        jdbcTemplate.execute("DELETE FROM email_templates");
        jdbcTemplate.execute("DELETE FROM email_accounts");
        jdbcTemplate.execute("DELETE FROM company_sources");
        jdbcTemplate.execute("DELETE FROM contacts WHERE full_name = 'Followup Test Contact'");
        jdbcTemplate.execute("DELETE FROM companies WHERE company_name = 'Followup Test Company'");
        authSessionMapper.delete(null);
        accountMapper.delete(null);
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

    /** 建一个启用的邮件模板（J16 规则 EMAIL 步骤要求 templateId 指向启用模板）。 */
    private long seedTemplate(long ownerId) {
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                INSERT INTO email_templates (id, owner_id, template_name, category, language,
                                             subject, body, enabled, usage_count, version)
                VALUES (?, ?, 'J16 Test Template', 'Follow-up', 'zh-CN',
                        'Subject', 'Body', TRUE, 0, 1)
                """, id, ownerId);
        return id;
    }

    // ---------------------------------------------------------------------
    // 规则生命周期 + 版本 + 变更历史
    // ---------------------------------------------------------------------

    @Test
    void ruleLifecycleVersionAndHistory() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        createContact(token, companyId, "rule@followup.test");
        long templateId = seedTemplate(ownerIdOf(OWNER_A_EMAIL));

        MvcResult create = postJson(token, "/api/v1/followup-rules",
                "{\"steps\":[{\"name\":\"Day 0\",\"delayDays\":0,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true},"
                        + "{\"name\":\"Day 3\",\"delayDays\":3,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true}]}");
        assertThat(statusOf(create)).isEqualTo(201);
        JsonNode rule = json(create).path("data").path("records").get(1);
        assertThat(rule.path("delayDays").asInt()).isEqualTo(3);
        assertThat(rule.path("openTasks").asLong()).isEqualTo(0L);

        JsonNode rules = json(getJson(token, "/api/v1/followup-rules")).path("data");
        assertThat(rules.path("version").asLong()).isGreaterThan(0L);
        assertThat(rules.path("stopConditions").isArray()).isTrue();
        assertThat(rules.path("history").get(0).path("event").asText())
                .isEqualTo("Created");

        // 启动计划 → 规则下出现 Day0 任务
        followupService.ensurePlanStarted(ownerIdOf(OWNER_A_EMAIL), companyId, null);
        JsonNode created = json(getJson(token, "/api/v1/followups?view=open&size=50")).path("data");
        assertThat(created.path("total").asLong()).isEqualTo(1L);
        long day0Id = created.path("records").get(0).path("id").asLong();

        // 更新规则（乐观锁 version）——取 Day 3（第二条）步骤，Day 0 不可编辑
        JsonNode meta = rules.path("records").get(1);
        MvcResult update = putJson(token, "/api/v1/followup-rules/" + meta.path("id").asText(),
                "{\"version\":" + meta.path("version").asLong() + ",\"delayDays\":5}");
        assertThat(statusOf(update)).isEqualTo(200);

        // 无未终结任务 → 真删除
        // 先完成 Day0 任务（完成会生成 Day3 下一步），再完成 Day3，规则下才无 open 任务
        MvcResult complete = postJson(token, "/api/v1/followups/" + day0Id + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"电话已联系\"}");
        assertThat(statusOf(complete)).isEqualTo(200);
        long day3Next = json(complete).path("data").path("next").path("id").asLong();
        assertThat(json(complete).path("data").path("next").path("ruleName").asText())
                .isEqualTo("Day 3");
        MvcResult complete3 = postJson(token, "/api/v1/followups/" + day3Next + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"第二轮回访\"}");
        assertThat(statusOf(complete3)).isEqualTo(200);
        MvcResult del = deleteJson(token, "/api/v1/followup-rules/" + meta.path("id").asText());
        assertThat(statusOf(del)).isEqualTo(200);
        assertThat(json(del).path("data").path("deleted").asBoolean()).isTrue();
        // 规则链共 2 步（Day 0 / Day 3），删除 Day 3 后只剩 Day 0
        assertThat(countRows("followup_rules")).isEqualTo(1L);
    }

    // ---------------------------------------------------------------------
    // F7：完成生成下一步，重复完成只生成一个
    // ---------------------------------------------------------------------

    @Test
    void completeGeneratesNextTaskOnceAndIsIdempotent() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        createContact(token, companyId, "next@followup.test");
        long templateId = seedTemplate(ownerIdOf(OWNER_A_EMAIL));

        postJson(token, "/api/v1/followup-rules",
                "{\"steps\":[{\"name\":\"Day 0\",\"delayDays\":0,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true},"
                        + "{\"name\":\"Day 3\",\"delayDays\":3,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true},"
                        + "{\"name\":\"Day 7\",\"delayDays\":7,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":false},"
                        + "{\"name\":\"Day 14\",\"delayDays\":14,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true},"
                        + "{\"name\":\"Day 30\",\"delayDays\":30,\"kind\":\"EMAIL\",\"templateId\":" + templateId
                        + ",\"enabled\":true}]}");
        followupService.ensurePlanStarted(ownerIdOf(OWNER_A_EMAIL), companyId, null);

        long day0 = firstTaskId(token);
        // 第一次完成：生成 Day3 下一步
        JsonNode first = json(postJson(token, "/api/v1/followups/" + day0 + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"已电话联系\"}")).path("data");
        assertThat(first.path("next").isNull()).isFalse();
        long nextId = first.path("next").path("id").asLong();
        assertThat(first.path("next").path("ruleName").asText()).isEqualTo("Day 3");

        // 重复完成同一任务：next 幂等指向同一任务，不新增行
        MvcResult again = mockMvc.perform(post("/api/v1/followups/" + day0 + "/complete")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"重复提交\"}"))
                .andReturn();
        assertThat(statusOf(again)).isEqualTo(200);
        JsonNode second = json(again).path("data").path("next");
        assertThat(second.path("id").asLong()).isEqualTo(nextId);

        assertThat(countTasksForRule(companyId, "Day 3")).isEqualTo(1L);
        // auto-next 历史只留一条（auto-plan 首步的 created 不计入）
        assertThat(countHistoryForTask(nextId, "created")).isEqualTo(1L);

        // 完成 Day3 → 下一启用步是 Day14（同规则链）
        MvcResult done3 = postJson(token, "/api/v1/followups/" + nextId + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"第二轮回访\"}");
        assertThat(statusOf(done3)).isEqualTo(200);
        JsonNode after3 = json(done3).path("data").path("next");
        assertThat(after3.path("ruleName").asText()).isEqualTo("Day 14");
        assertThat(countTasksForRule(companyId, "Day 14")).isEqualTo(1L);
        long day14 = after3.path("id").asLong();

        // 完成 Day14 → 下一启用步是 Day30
        MvcResult done14 = postJson(token, "/api/v1/followups/" + day14 + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"第三轮回访\"}");
        assertThat(statusOf(done14)).isEqualTo(200);
        assertThat(json(done14).path("data").path("next").path("ruleName").asText())
                .isEqualTo("Day 30");
        long day30 = json(done14).path("data").path("next").path("id").asLong();

        // 完成 Day30 → 链尾，next 为 null
        MvcResult done30 = postJson(token, "/api/v1/followups/" + day30 + "/complete",
                "{\"outcome\":\"HANDLED_OUTSIDE\",\"note\":\"链尾完成\"}");
        assertThat(statusOf(done30)).isEqualTo(200);
        // 链尾：响应不含 next 字段（Jackson 丢弃 null；用 has 判定缺失）
        assertThat(json(done30).path("data").has("next")).isFalse();
        assertThat(countTasksForRule(companyId, "Day 3")).isEqualTo(0L);
        assertThat(countTasksForRule(companyId, "Day 7")).isEqualTo(0L);
        assertThat(countTasksForRule(companyId, "Day 14")).isEqualTo(0L);
        assertThat(countTasksForRule(companyId, "Day 30")).isEqualTo(0L);
    }

    // ---------------------------------------------------------------------
    // F4：恢复挪回今天 / 阻断 409
    // ---------------------------------------------------------------------

    @Test
    void resumeMovesOverdueTaskBackTodayAndBlocksOnArchivedCompany() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        long contactId = createContact(token, companyId, "resume@followup.test");
        String yesterday = LocalDate.now().minusDays(1).toString();
        long taskId = createManualTask(token, companyId, yesterday, contactId);

        // 逾期任务 pause → resume 挪回今天 10:00
        assertThat(statusOf(postJson(token, "/api/v1/followups/" + taskId + "/pause",
                "{\"reason\":\"出差暂停\"}"))).isEqualTo(200);
        JsonNode resumed = json(postJson(token, "/api/v1/followups/" + taskId + "/resume",
                "{}")).path("data");
        assertThat(resumed.path("movedToToday").asBoolean()).isTrue();
        // Vue resumeTask 契约：{task: FollowupTaskFull, movedToToday}
        assertThat(resumed.path("task").path("state").asText()).isEqualTo("PENDING");
        long dueMs = resumed.path("task").path("dueAt").asLong();
        assertThat(java.time.Instant.ofEpochMilli(dueMs).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .toLocalTime().getHour()).isEqualTo(10);

        // 公司归档后恢复被阻断：409 + blockers（先重新暂停，再归档，再恢复）
        assertThat(statusOf(postJson(token, "/api/v1/followups/" + taskId + "/pause",
                "{\"reason\":\"再次暂停\"}"))).isEqualTo(200);
        assertThat(statusOf(deleteWithBody(token, "/api/v1/companies/" + companyId,
                "{\"reason\":\"测试归档\"}"))).isEqualTo(200);
        MvcResult blocked = mockMvc.perform(post("/api/v1/followups/" + taskId + "/resume")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{}"))
                .andReturn();
        assertThat(statusOf(blocked)).isEqualTo(409);
        JsonNode blockers = json(blocked).path("details").path("blockers");
        assertThat(blockers.isArray()).isTrue();
        assertThat(blockers.toString()).contains("COMPANY_ARCHIVED");
    }

    // ---------------------------------------------------------------------
    // 停止矩阵：抑制创建 → 自动停止 + 留痕
    // ---------------------------------------------------------------------

    @Test
    void suppressionStopsOpenTasksAndRecordsHistory() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        long contactId = createContact(token, companyId, "suppressed@followup.test");
        long templateId = seedTemplate(ownerIdOf(OWNER_A_EMAIL));
        assertThat(statusOf(postJson(token, "/api/v1/followup-rules",
                "{\"steps\":[{\"name\":\"Day 0\",\"delayDays\":0,\"kind\":\"EMAIL\",\"templateId\":"
                        + templateId + ",\"enabled\":true}]}"))).isEqualTo(201);
        followupService.ensurePlanStarted(ownerIdOf(OWNER_A_EMAIL), companyId, contactId);
        long taskId = firstTaskId(token);

        jdbcTemplate.update("INSERT INTO email_suppressions (id, owner_id, email, reason, type, "
                + "source, created_at) VALUES (?, ?, ?, 'UNSUBSCRIBED', 'EMAIL', 'TEST', now())",
                IdWorker.getId(), ownerIdOf(OWNER_A_EMAIL), "suppressed@followup.test");
        int stopped = followupService.onSuppressionCreated(ownerIdOf(OWNER_A_EMAIL),
                "suppressed@followup.test", "UNSUBSCRIBED");
        assertThat(stopped).isEqualTo(1);

        JsonNode detail = json(getJson(token, "/api/v1/followups/" + taskId)).path("data");
        assertThat(detail.path("state").asText()).isEqualTo("CANCELLED");
        // 退订与退信分开标注（stopReasonFor 区分 UNSUBSCRIBED / EMAIL_SUPPRESSED）
        assertThat(detail.path("stopReason").asText()).isEqualTo("UNSUBSCRIBED");
        assertThat(detail.path("canSend").asBoolean()).isFalse();

        JsonNode history = json(getJson(token, "/api/v1/followup-history")).path("data");
        assertThat(history.path("records").get(0).path("event").asText()).isEqualTo("Auto_stopped");
        assertThat(history.path("counts").path("auto").asLong()).isEqualTo(1L);
    }

    // ---------------------------------------------------------------------
    // 时区边界：今日/逾期按 Owner 时区
    // ---------------------------------------------------------------------

    @Test
    void todayBoundaryFollowsOwnerTimezone() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long ownerId = ownerIdOf(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        createContact(token, companyId, "tz@followup.test");
        long templateId = seedTemplate(ownerIdOf(OWNER_A_EMAIL));
        assertThat(statusOf(postJson(token, "/api/v1/followup-rules",
                "{\"steps\":[{\"name\":\"Day 0\",\"delayDays\":0,\"kind\":\"EMAIL\",\"templateId\":"
                        + templateId + ",\"enabled\":true}]}"))).isEqualTo(201);

        // Owner 时区切到 America/Los_Angeles（owner_settings 行由 bootstrap 创建则更新，否则插入）
        jdbcTemplate.update("""
                INSERT INTO owner_settings (id, owner_id, followup) VALUES (?, ?, ?::jsonb)
                ON CONFLICT (owner_id) DO UPDATE SET followup = EXCLUDED.followup
                """, ownerId, ownerId,
                "{\"workingHours\":{\"start\":\"09:00\",\"end\":\"18:00\",\"timezone\":\"America/Los_Angeles\"},"
                        + "\"autoCreateTasks\":true}");

        followupService.ensurePlanStarted(ownerId, companyId, null);
        // LA 今日 10:00 = UTC 18:00（冬令时）；Asia/Shanghai 已是次日 02:00
        JsonNode today = json(getJson(token, "/api/v1/followups/today")).path("data");
        assertThat(today.path("total").asLong()).isEqualTo(1L);
        assertThat(today.path("records").get(0).path("display").asText()).isEqualTo("DUE");

        // 日历：今天这个键有 open=1
        String month = LocalDate.now(java.time.ZoneId.of("America/Los_Angeles"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM"));
        JsonNode calendar = json(getJson(token, "/api/v1/followups/calendar?month=" + month))
                .path("data");
        String todayKey = LocalDate.now(java.time.ZoneId.of("America/Los_Angeles"))
                .format(DateTimeFormatter.ISO_LOCAL_DATE);
        assertThat(calendar.path("days").path(todayKey).path("open").asLong()).isEqualTo(1L);

        // 逾期桶参数（OverdueTasksView 契约）
        JsonNode overdue = json(getJson(token, "/api/v1/followups/overdue?overdue=1-3"))
                .path("data");
        assertThat(overdue.path("total").asLong()).isEqualTo(0L);
    }

    // ---------------------------------------------------------------------
    // 批量 + 列表分页 + 统计（Q-31 数据正确性）
    // ---------------------------------------------------------------------

    @Test
    void bulkPauseListPaginationAndStats() throws Exception {
        String token = login(OWNER_A_EMAIL);
        long companyId = createCompany(token);
        createContact(token, companyId, "bulk@followup.test");

        long[] ids = new long[25];
        for (int i = 0; i < 25; i++) {
            ids[i] = createManualTask(token, companyId, LocalDate.now().plusDays(i).toString());
        }

        JsonNode page1 = json(getJson(token, "/api/v1/followups?page=1&size=20")).path("data");
        assertThat(page1.path("records").size()).isEqualTo(20);
        assertThat(page1.path("total").asLong()).isEqualTo(25L);
        assertThat(page1.path("stats").path("open").asLong()).isEqualTo(25L);

        JsonNode page2 = json(getJson(token, "/api/v1/followups?page=2&size=20")).path("data");
        assertThat(page2.path("records").size()).isEqualTo(5);

        // 批量暂停 3 个
        String idsParam = java.util.Arrays.stream(ids).limit(3)
                .mapToObj(String::valueOf).reduce((a, b) -> a + "," + b).orElse("");
        MvcResult bulk = mockMvc.perform(post("/api/v1/followups/bulk")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"ids\":[" + idsParam + "],\"action\":\"pause\",\"reason\":\"批量暂停\"}"))
                .andReturn();
        assertThat(statusOf(bulk)).isEqualTo(200);
        JsonNode bulkData = json(bulk).path("data");
        assertThat(bulkData.path("done").asInt()).isEqualTo(3);
        assertThat(bulkData.path("failed").size()).isEqualTo(0);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM followup_tasks WHERE state = 'paused'", Long.class))
                .isEqualTo(3L);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM followup_tasks WHERE state = 'open'", Long.class))
                .isEqualTo(22L);
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private long firstTaskId(String token) throws Exception {
        JsonNode data = json(getJson(token, "/api/v1/followups?view=open&size=50")).path("data");
        assertThat(data.path("total").asLong()).isGreaterThanOrEqualTo(1L);
        return data.path("records").get(0).path("id").asLong();
    }

    private long createManualTask(String token, long companyId, String dueAt) throws Exception {
        return createManualTask(token, companyId, dueAt, null);
    }

    private long createManualTask(String token, long companyId, String dueAt, Long contactId)
            throws Exception {
        String contact = contactId == null ? "null" : contactId.toString();
        MvcResult result = mockMvc.perform(post("/api/v1/followups")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"companyId\":" + companyId + ",\"kind\":\"EMAIL\",\"contactId\":"
                                + contact + ",\"dueAt\":\"" + dueAt + "\",\"note\":\"手动任务\"}"))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("id").asLong();
    }

    private long createCompany(String token) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/companies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"companyName\":\"Followup Test Company\",\"website\":\"https://t.example\","
                                + "\"countryCode\":\"US\",\"sourceNote\":\"J16 integration test\",\"source\":\"MANUAL\"}"))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("id").asLong();
    }

    private long createContact(String token, long companyId, String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/contacts")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"companyId\":\"" + companyId + "\",\"fullName\":\"Followup Test Contact\","
                                + "\"email\":\"" + email + "\",\"source\":\"MANUAL\"}"))
                .andReturn();
        assertThat(statusOf(result)).isEqualTo(201);
        return json(result).path("data").path("id").asLong();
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

    private MvcResult putJson(String token, String path, String body) throws Exception {
        return mockMvc.perform(put(path)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content(body))
                .andReturn();
    }

    private MvcResult deleteJson(String token, String path) throws Exception {
        return mockMvc.perform(delete(path)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{}"))
                .andReturn();
    }

    private MvcResult deleteWithBody(String token, String path, String body) throws Exception {
        return mockMvc.perform(delete(path)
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

    private long countRows(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private long countTasksForRule(long companyId, String ruleName) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM followup_tasks t JOIN followup_rules r ON r.id = t.rule_id "
                        + "WHERE t.company_id = ? AND r.name = ? AND t.state IN ('open', 'paused')",
                Long.class, companyId, ruleName);
    }

    private long countHistory(String actionContains, String actor) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM followup_task_history WHERE action = ? AND actor_label = ?",
                Long.class, actionContains, actor);
    }

    private long countHistoryForTask(long taskId, String action) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM followup_task_history WHERE task_id = ? AND action = ?",
                Long.class, taskId, action);
    }
}
