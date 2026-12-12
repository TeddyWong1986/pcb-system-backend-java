package com.pcb.leadintelligence.platform.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Q-02 迁移子项：真实 PostgreSQL 干净库执行迁移、二次启动验证、约束证据。
 *
 * <p>运行方式：
 * <ul>
 *   <li>外部实例：{@code -Dpcb.test.postgres.url=jdbc:postgresql://host:5432/postgres}</li>
 *   <li>Testcontainers：{@code docker} 可用时自动拉起 postgres:16-alpine</li>
 * </ul>
 */
@SpringBootTest
class FlywayMigrationPostgresTest {

    private static final String DB_NAME = "pcb_j03_flyway_" + System.nanoTime();

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.start();
        TestPostgres.createDatabase(DB_NAME);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    private Flyway flyway;

    @Test
    void cleanDatabaseAppliesV1AndSecondStartupAppliesNothing() throws Exception {
        // 上下文启动即完成干净库迁移（Flyway 在 DataSource 初始化时执行）。
        assertThat(tableExists("companies")).isTrue();
        assertThat(tableExists("contacts")).isTrue();
        assertThat(tableExists("audit_events")).isTrue();
        assertThat(tableExists("idempotency_records")).isTrue();
        // V2（J05）：Owner 账号、会话与 refresh 留档。
        assertThat(tableExists("users")).isTrue();
        assertThat(tableExists("auth_sessions")).isTrue();
        assertThat(tableExists("auth_refresh_history")).isTrue();
        // V3（J06）：公司扩展列与来源表。
        assertThat(tableExists("company_sources")).isTrue();
        assertThat(columnExists("companies", "region")).isTrue();
        assertThat(columnExists("companies", "revenue_period")).isTrue();
        assertThat(columnExists("companies", "email")).isTrue();
        assertThat(columnExists("companies", "archived_by")).isTrue();
        assertThat(columnExists("companies", "last_contact_at")).isTrue();
        assertThat(columnExists("companies", "merged_into")).isTrue();
        assertThat(columnExists("companies", "completeness")).isTrue();
        // V4（J07）：联系人来源/归档人列与导入批次表。
        assertThat(tableExists("contact_import_batches")).isTrue();
        assertThat(columnExists("contacts", "source")).isTrue();
        assertThat(columnExists("contacts", "source_url")).isTrue();
        assertThat(columnExists("contacts", "archived_by")).isTrue();

        // V6（J09）：Outbox/Inbox、死信、作业表。
        assertThat(tableExists("outbox_events")).isTrue();
        assertThat(tableExists("consumer_inbox")).isTrue();
        assertThat(tableExists("dead_letter_events")).isTrue();
        assertThat(tableExists("crawl_tasks")).isTrue();
        assertThat(columnExists("crawl_tasks", "lease_token")).isTrue();
        assertThat(columnExists("crawl_tasks", "cancel_requested_at")).isTrue();
        assertThat(columnExists("crawl_tasks", "terminal_reason")).isTrue();
        // V7（J09）：结果回执唯一键。
        assertThat(tableExists("crawl_task_results")).isTrue();
        assertThat(columnExists("crawl_task_results", "event_id")).isTrue();

        List<String> history = migrationHistory();
        // Flyway 把迁移描述中的下划线规范化为空格：1 / root and core tables。
        assertThat(history).anyMatch(entry -> entry.startsWith("1\t") && entry.contains("root and core tables"));
        assertThat(history).anyMatch(entry -> entry.startsWith("2\t") && entry.contains("owner accounts and sessions"));
        assertThat(history).anyMatch(entry -> entry.startsWith("3\t") && entry.contains("crm tables"));
        assertThat(history).anyMatch(entry -> entry.startsWith("4\t") && entry.contains("contact crm tables"));
        // V5（J08 联调）：products 列类型修正。
        assertThat(history).anyMatch(entry -> entry.startsWith("5\t") && entry.contains("products column text"));
        // V6（J09）：消息基座与作业表。
        assertThat(history).anyMatch(entry -> entry.startsWith("6\t") && entry.contains("outbox inbox and jobs"));
        // V7（J09）：结果回执审计表（幂等约束）。
        assertThat(history).anyMatch(entry -> entry.startsWith("7\t") && entry.contains("crawl task results"));
        // V8（J10）：Owner 设置与凭据库（密文只存 credential_vault，绝不进设置/导出）。
        assertThat(tableExists("owner_settings")).isTrue();
        assertThat(tableExists("credential_vault")).isTrue();
        assertThat(columnExists("owner_settings", "version")).isTrue();
        assertThat(columnExists("credential_vault", "ciphertext")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("8\t") && entry.contains("owner settings and credential vault"));
        // V9（J11）：原始数据层（raw_data/import_batches/crawl_task_logs/search_history 镜像表）。
        assertThat(tableExists("raw_data")).isTrue();
        assertThat(tableExists("import_batches")).isTrue();
        assertThat(tableExists("crawl_task_logs")).isTrue();
        assertThat(columnExists("raw_data", "company_id")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("9\t") && entry.contains("raw data"));
        // V10（J12）：数据中心清洗与去重表。
        assertThat(tableExists("normalized_versions")).isTrue();
        assertThat(tableExists("duplicate_review_cases")).isTrue();
        assertThat(tableExists("duplicate_decisions")).isTrue();
        assertThat(tableExists("import_batch_rows")).isTrue();
        assertThat(columnExists("raw_data", "rejected_reason")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("10\t")
                && entry.contains("datacenter cleaning dedupe"));
        // V11（J13）：邮件账号、模板版本账本、预览指纹、审批快照、发送作业、抑制与收件箱。
        assertThat(tableExists("email_accounts")).isTrue();
        assertThat(tableExists("email_templates")).isTrue();
        assertThat(tableExists("email_template_versions")).isTrue();
        assertThat(tableExists("email_previews")).isTrue();
        assertThat(tableExists("email_approvals")).isTrue();
        assertThat(tableExists("email_send_jobs")).isTrue();
        assertThat(tableExists("email_suppressions")).isTrue();
        assertThat(tableExists("email_inbox_messages")).isTrue();
        assertThat(columnExists("email_accounts", "checkpoint")).isTrue();
        assertThat(columnExists("email_send_jobs", "idempotency_key")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("11\t")
                && entry.contains("email accounts templates preview approval"));
        // V12（J15）：发送作业租约/三分法列 + Campaign 表；V13：Campaign 逐人状态约束放宽。
        assertThat(tableExists("email_campaigns")).isTrue();
        assertThat(tableExists("email_campaign_targets")).isTrue();
        assertThat(columnExists("email_send_jobs", "lease_token")).isTrue();
        assertThat(columnExists("email_send_jobs", "message_id")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("12\t")
                && entry.contains("email send jobs lease and campaigns"));
        assertThat(history).anyMatch(entry -> entry.startsWith("13\t")
                && entry.contains("email campaign target statuses"));
        // V14（J15）：抑制名单 type/note/source/removed_* 列（软删除保留审计）。
        assertThat(columnExists("email_suppressions", "type")).isTrue();
        assertThat(columnExists("email_suppressions", "note")).isTrue();
        assertThat(columnExists("email_suppressions", "source")).isTrue();
        assertThat(columnExists("email_suppressions", "removed_at")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("14\t")
                && entry.contains("email suppression note source"));
        // V15（J16）：跟进规则/任务/活动历史三表 + open 规则部分唯一索引。
        assertThat(tableExists("followup_rules")).isTrue();
        assertThat(tableExists("followup_tasks")).isTrue();
        assertThat(tableExists("followup_task_history")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("15\t")
                && entry.contains("followup rules tasks history"));
        // V16（J16）：跟进规则变更历史（规则版本留痕）。
        assertThat(tableExists("followup_rule_history")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("16\t")
                && entry.contains("followup rule history"));
        // V17（J18）：备份作业（状态机 + 租约 + 保留策略）。
        assertThat(tableExists("backup_jobs")).isTrue();
        assertThat(columnExists("backup_jobs", "lease_owner")).isTrue();
        assertThat(columnExists("backup_jobs", "checksum")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("17\t")
                && entry.contains("backup jobs"));
        // V18（J20）：海关交易记录（未知金额可空、来源记录去重、批次幂等键）。
        assertThat(tableExists("trade_records")).isTrue();
        assertThat(columnExists("trade_records", "source_record_id")).isTrue();
        assertThat(columnExists("trade_records", "quantity_unit")).isTrue();
        assertThat(columnExists("trade_records", "currency")).isTrue();
        assertThat(columnExists("trade_records", "company_id")).isTrue();
        assertThat(columnExists("import_batches", "idempotency_key")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("18\t")
                && entry.contains("customs trade records"));
        // V19（J21）：AI 运行台账、分析/评分结果、邮件草稿；外发字段与失败键留痕。
        assertThat(tableExists("ai_runs")).isTrue();
        assertThat(tableExists("ai_analyses")).isTrue();
        assertThat(tableExists("ai_drafts")).isTrue();
        assertThat(columnExists("ai_runs", "request_id")).isTrue();
        assertThat(columnExists("ai_runs", "error_key")).isTrue();
        assertThat(columnExists("ai_runs", "shared_fields")).isTrue();
        assertThat(columnExists("ai_analyses", "suggested_grade")).isTrue();
        assertThat(columnExists("ai_drafts", "chinese_explanation")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("19\t")
                && entry.contains("ai workspace"));
        // V20（J22）：商机 / RFQ / 报价 / 报价版本快照 / 销售事件；收件箱补充归因列。
        assertThat(tableExists("opportunities")).isTrue();
        assertThat(tableExists("rfqs")).isTrue();
        assertThat(tableExists("quotations")).isTrue();
        assertThat(tableExists("quotation_versions")).isTrue();
        assertThat(tableExists("sales_events")).isTrue();
        assertThat(columnExists("opportunities", "version")).isTrue();
        assertThat(columnExists("opportunities", "value")).isTrue();
        assertThat(columnExists("rfqs", "source_email_id")).isTrue();
        assertThat(columnExists("quotations", "total_amount")).isTrue();
        assertThat(columnExists("quotations", "valid_until")).isTrue();
        assertThat(columnExists("quotation_versions", "snapshot")).isTrue();
        assertThat(columnExists("email_inbox_messages", "company_id")).isTrue();
        assertThat(columnExists("email_inbox_messages", "handled_at")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("20\t")
                && entry.contains("sales opportunities rfqs quotations"));
        // V21（J23）：Analytics 窗口查询索引（入站 received_at、作业 owner+company+status）。
        assertThat(indexExists("idx_email_inbox_messages_owner_received")).isTrue();
        assertThat(indexExists("idx_email_send_jobs_owner_company_status")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("21\t")
                && entry.contains("analytics query indexes"));
        // V22（J14）：IMAP 游标、同步台账与收件箱回复链路列（分类/关联/已读/抑制）。
        assertThat(tableExists("email_imap_sync_state")).isTrue();
        assertThat(tableExists("email_sync_tasks")).isTrue();
        assertThat(columnExists("email_imap_sync_state", "uid_validity")).isTrue();
        assertThat(columnExists("email_imap_sync_state", "last_uid")).isTrue();
        assertThat(columnExists("email_sync_tasks", "duplicates")).isTrue();
        assertThat(columnExists("email_sync_tasks", "bounces")).isTrue();
        assertThat(columnExists("email_inbox_messages", "uid")).isTrue();
        assertThat(columnExists("email_inbox_messages", "uid_validity")).isTrue();
        assertThat(columnExists("email_inbox_messages", "kind")).isTrue();
        assertThat(columnExists("email_inbox_messages", "association")).isTrue();
        assertThat(columnExists("email_inbox_messages", "matched_send_job_id")).isTrue();
        assertThat(columnExists("email_inbox_messages", "read_at")).isTrue();
        assertThat(columnExists("email_inbox_messages", "suppressed")).isTrue();
        assertThat(indexExists("uk_email_inbox_messages_uid")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("22\t")
                && entry.contains("email imap inbox reply suppression"));

        // V23（API-08.04）：导入批次账本的逐行结果汇总列（J12 的 insertFull/updateStats 依赖）。
        assertThat(columnExists("import_batches", "created")).isTrue();
        assertThat(columnExists("import_batches", "linked")).isTrue();
        assertThat(columnExists("import_batches", "review")).isTrue();
        assertThat(columnExists("import_batches", "skipped")).isTrue();
        assertThat(columnExists("import_batches", "failed")).isTrue();
        assertThat(history).anyMatch(entry -> entry.startsWith("23\t")
                && entry.contains("import batch outcome counts"));

        // 二次启动：同一进程内再次 migrate()，Flyway 应识别已应用且无待执行迁移。
        int applied = flyway.migrate().migrationsExecuted;
        assertThat(applied).isZero();
        assertThat(migrationHistory()).hasSize(23);
    }

    // ---- V20（J22）：同一封邮件只能建一张 RFQ -------------------------------

    @Test
    void sameSourceEmailCannotProduceTwoRfqs() throws Exception {
        long companyId = insertCompanyReturningId(21L, "v20-mail.com", "V20 Mail");
        exec("INSERT INTO email_inbox_messages (id, owner_id, message_id, direction)"
                + " VALUES (9701, 21, 'v20-inbound-1', 'INBOUND')");
        exec("INSERT INTO rfqs (id, owner_id, code, company_id, source_email_id)"
                + " VALUES (9702, 21, 'RFQ-2026-9701', " + companyId + ", 9701)");
        assertThatThrownBy(() -> exec("INSERT INTO rfqs (id, owner_id, code, company_id, source_email_id)"
                + " VALUES (9703, 21, 'RFQ-2026-9702', " + companyId + ", 9701)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_rfqs_owner_source_email");
    }

    @Test
    void quotationSnapshotIsImmutablePerVersion() throws Exception {
        long companyId = insertCompanyReturningId(22L, "v20-snap.com", "V20 Snap");
        exec("INSERT INTO quotations (id, owner_id, code, company_id, product, quantity, unit_price,"
                + " currency, total_amount, valid_until)"
                + " VALUES (9711, 22, 'QT-2026-9711', " + companyId + ", 'PCB', 10, 1.5, 'USD', 15.00,"
                + " CURRENT_DATE + 10)");
        exec("INSERT INTO quotation_versions (id, owner_id, quotation_id, version, status, total_amount,"
                + " snapshot) VALUES (9712, 22, 9711, 1, 'DRAFT', 15.00, '{\"totalAmount\":15.00}'::jsonb)");
        assertThatThrownBy(() -> exec("INSERT INTO quotation_versions (id, owner_id, quotation_id, version,"
                + " status, total_amount, snapshot)"
                + " VALUES (9713, 22, 9711, 1, 'SENT', 15.00, '{\"totalAmount\":15.00}'::jsonb)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_quotation_versions");
    }

    // ---- V7（J09）：结果回执幂等约束 ----------------------------------------

    @Test
    void uniqueConstraintRejectsDuplicateResultAttempt() throws Exception {
        exec("INSERT INTO crawl_tasks (id, owner_id, task_name, source_type, status, attempt, max_attempts,"
                + " due_at, version, created_at, updated_at)"
                + " VALUES (9601, 8, 'V7 Task', 'LINKEDIN', 'PENDING', 0, 5, now(), 0, now(), now())");
        exec("INSERT INTO crawl_task_results (id, task_id, owner_id, attempt, status, total_found,"
                + " imported_count, duplicate_count, failed_count, event_id, recorded_at)"
                + " VALUES (9602, 9601, 8, 1, 'COMPLETED', 10, 8, 1, 1,"
                + " '11111111-1111-1111-1111-111111111102'::uuid, now())");
        assertThatThrownBy(() -> exec("INSERT INTO crawl_task_results (id, task_id, owner_id, attempt, status,"
                + " total_found, imported_count, duplicate_count, failed_count, event_id, recorded_at)"
                + " VALUES (9603, 9601, 8, 1, 'COMPLETED', 10, 8, 1, 1,"
                + " '11111111-1111-1111-1111-111111111103'::uuid, now())"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_crawl_task_results_attempt");
    }

    @Test
    void checkConstraintRejectsUnknownUserRole() throws Exception {
        assertThatThrownBy(() -> exec(
                "INSERT INTO users (id, owner_id, email, normalized_email, password_hash, role, state)"
                        + " VALUES (9401, 9401, 'a@b.test', 'a@b.test', 'h', 'ADMIN', 'active')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_users_role");
    }

    @Test
    void uniqueConstraintRejectsDuplicateNormalizedEmail() throws Exception {
        exec("INSERT INTO users (id, owner_id, email, normalized_email, password_hash, role, state)"
                + " VALUES (9410, 9410, 'dup@b.test', 'dup@b.test', 'h', 'OWNER', 'active')");
        assertThatThrownBy(() -> exec(
                "INSERT INTO users (id, owner_id, email, normalized_email, password_hash, role, state)"
                        + " VALUES (9411, 9411, 'DUP@b.test', 'dup@b.test', 'h', 'OWNER', 'active')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_users_normalized_email");
    }

    @Test
    void foreignKeyRejectsSessionForUnknownUser() throws Exception {
        assertThatThrownBy(() -> exec(
                "INSERT INTO auth_sessions (id, user_id, owner_id, refresh_digest, state, idle_expires_at,"
                        + " absolute_expires_at)"
                        + " VALUES ('s-orphan', 999999, 1, repeat('a', 64), 'active', now(), now() + interval '1 day')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("auth_sessions_user_id_fkey");
    }

    @Test
    void uniqueConstraintRejectsDuplicateRefreshDigest() throws Exception {
        exec("INSERT INTO users (id, owner_id, email, normalized_email, password_hash, role, state)"
                + " VALUES (9420, 9420, 's@b.test', 's@b.test', 'h', 'OWNER', 'active')");
        exec("INSERT INTO auth_sessions (id, user_id, owner_id, refresh_digest, state, idle_expires_at,"
                + " absolute_expires_at)"
                + " VALUES ('s-dup-1', 9420, 9420, repeat('b', 64), 'active', now(), now() + interval '1 day')");
        assertThatThrownBy(() -> exec(
                "INSERT INTO auth_sessions (id, user_id, owner_id, refresh_digest, state, idle_expires_at,"
                        + " absolute_expires_at)"
                        + " VALUES ('s-dup-2', 9420, 9420, repeat('b', 64), 'active', now(), now() + interval '1 day')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_auth_sessions_refresh_digest");
    }

    @Test
    void uniqueConstraintRejectsDuplicateOwnerDomain() throws Exception {
        insertCompany(1L, "acme.com", "Acme One");
        assertThatThrownBy(() -> insertCompany(1L, "acme.com", "Acme Two"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_companies_owner_domain");
    }

    @Test
    void uniqueConstraintAllowsSameDomainAcrossOwners() throws Exception {
        insertCompany(1L, "shared.com", "Owner One Co");
        insertCompany(2L, "shared.com", "Owner Two Co");
        // 本测试与同类的其他用例共享数据库，按域名计数避免相互污染。
        assertThat(countByDomain("shared.com")).isEqualTo(2);
    }

    @Test
    void foreignKeyRejectsContactForUnknownCompany() throws Exception {
        assertThatThrownBy(() -> exec(
                "INSERT INTO contacts (id, owner_id, company_id, full_name) VALUES (9201, 1, 999999, 'nobody')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("fk_contacts_company");
    }

    @Test
    void checkConstraintRejectsUnknownIdempotencyStatus() throws Exception {        assertThatThrownBy(() -> exec(
                "INSERT INTO idempotency_records (id, owner_id, operation_id, idempotency_key, method, path,"
                        + " request_fingerprint, status, expires_at)"
                        + " VALUES (9301, 1, 'company.create', 'k', 'POST', '/api/v1/companies',"
                        + " 'f' || 'f', 'BOGUS', now())"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_idempotency_status");
    }

    @Test
    void scopeUniqueConstraintRejectsDuplicateScope() throws Exception {
        exec("INSERT INTO idempotency_records (id, owner_id, operation_id, idempotency_key, method, path,"
                + " request_fingerprint, status, expires_at)"
                + " VALUES (9302, 1, 'company.create', 'dup', 'POST', '/api/v1/companies',"
                + " 'aaaa', 'COMPLETED', now())");
        assertThatThrownBy(() -> exec(
                "INSERT INTO idempotency_records (id, owner_id, operation_id, idempotency_key, method, path,"
                        + " request_fingerprint, status, expires_at)"
                        + " VALUES (9303, 1, 'company.create', 'dup', 'POST', '/api/v1/companies',"
                        + " 'bbbb', 'IN_PROGRESS', now())"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_idempotency_scope");
    }

    // ---- V4（J07）：联系人邮箱唯一性口径与枚举约束 ---------------------------

    @Test
    void contactEmailIsUniqueWithinCompanyOnly() throws Exception {
        long companyA = insertCompanyReturningId(3L, "v4-a.com", "V4 A");
        long companyB = insertCompanyReturningId(3L, "v4-b.com", "V4 B");
        insertContact(9501, 3L, companyA, "same@v4.test");
        // 同公司同邮箱（大小写不同）→ 部分唯一索引拒绝。
        assertThatThrownBy(() -> insertContact(9502, 3L, companyA, "SAME@v4.test"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_contacts_company_email_active");
        // 跨公司同邮箱是合法业务场景（D-M1-22）。
        insertContact(9503, 3L, companyB, "same@v4.test");
        assertThat(countContactsByEmail("same@v4.test")).isEqualTo(2);
    }

    @Test
    void archivedContactReleasesEmailSlot() throws Exception {
        long company = insertCompanyReturningId(4L, "v4-arch.com", "V4 Arch");
        insertContact(9511, 4L, company, "freed@v4.test");
        exec("UPDATE contacts SET archived_at = now() WHERE id = 9511");
        // 归档行不占位，同一邮箱可再次录入（与 Service 的 ensureEmailAvailable 口径一致）。
        insertContact(9512, 4L, company, "freed@v4.test");
        assertThat(countContactsByEmail("freed@v4.test")).isEqualTo(2);
    }

    @Test
    void checkConstraintRejectsUnknownContactSource() throws Exception {
        long company = insertCompanyReturningId(5L, "v4-src.com", "V4 Src");
        assertThatThrownBy(() -> exec(
                "INSERT INTO contacts (id, owner_id, company_id, full_name, source, version)"
                        + " VALUES (9521, 5, " + company + ", 'Bad Source', 'CARRIER_PIGEON', 1)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_contacts_source");
    }

    @Test
    void checkConstraintRejectsUnknownContactEmailStatus() throws Exception {
        long company = insertCompanyReturningId(6L, "v4-mail.com", "V4 Mail");
        assertThatThrownBy(() -> exec(
                "INSERT INTO contacts (id, owner_id, company_id, full_name, email, email_status, version)"
                        + " VALUES (9531, 6, " + company + ", 'Bad Status', 'x@v4.test', 'MAYBE', 1)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_contacts_email_status");
    }

    @Test
    void checkConstraintRejectsNonLinkedinUrl() throws Exception {
        long company = insertCompanyReturningId(7L, "v4-li.com", "V4 Li");
        assertThatThrownBy(() -> exec(
                "INSERT INTO contacts (id, owner_id, company_id, full_name, linkedin_url, version)"
                        + " VALUES (9541, 7, " + company + ", 'Bad Link', 'https://facebook.com/x', 1)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_contacts_linkedin_url");
    }

    @Test
    void checkConstraintRejectsUnknownImportBatchStatus() throws Exception {
        assertThatThrownBy(() -> exec(
                "INSERT INTO contact_import_batches (id, owner_id, file_name, source, license, status)"
                        + " VALUES (9551, 1, 'x.csv', 'CSV_IMPORT', 'x', 'PARTIAL')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_contact_import_batches_status");
    }

    // ---- helpers -----------------------------------------------------------

    private boolean tableExists(String table) throws SQLException {
        try (Connection connection = connection();
             ResultSet rs = connection.getMetaData().getTables(null, null, table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    private boolean columnExists(String table, String column) throws SQLException {
        try (Connection connection = connection();
             ResultSet rs = connection.getMetaData().getColumns(null, null, table, column)) {
            return rs.next();
        }
    }

    private boolean indexExists(String indexName) throws SQLException {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT 1 FROM pg_indexes WHERE schemaname = 'public' AND indexname = '"
                             + indexName + "'")) {
            return rs.next();
        }
    }

    private List<String> migrationHistory() throws SQLException {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT version || '\t' || description FROM flyway_schema_history ORDER BY installed_rank")) {
            List<String> versions = new java.util.ArrayList<>();
            while (rs.next()) {
                versions.add(rs.getString(1));
            }
            return versions;
        }
    }

    private int countByDomain(String domain) throws Exception {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM companies WHERE domain = '" + domain + "'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private int countContactsByEmail(String email) throws Exception {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM contacts WHERE lower(email) = lower('" + email + "')")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void insertCompany(long ownerId, String domain, String name) throws Exception {
        exec("INSERT INTO companies (id, owner_id, company_name, domain, state, version)"
                + " VALUES (" + nextId() + ", " + ownerId + ", '" + name + "', '" + domain + "', 'active', 0)");
    }

    /** 插入公司并返回其主键，供联系人用例建立外键关系。 */
    private long insertCompanyReturningId(long ownerId, String domain, String name) throws Exception {
        long id = nextId();
        exec("INSERT INTO companies (id, owner_id, company_name, domain, state, version)"
                + " VALUES (" + id + ", " + ownerId + ", '" + name + "', '" + domain + "', 'active', 0)");
        return id;
    }

    private void insertContact(long id, long ownerId, long companyId, String email) throws Exception {
        exec("INSERT INTO contacts (id, owner_id, company_id, full_name, email, email_status, source, version)"
                + " VALUES (" + id + ", " + ownerId + ", " + companyId + ", 'Seed Contact', "
                + (email == null ? "NULL" : "'" + email + "'") + ", "
                + (email == null ? "NULL" : "'UNVERIFIED'") + ", 'MANUAL', 1)");
    }

    private long nextId() throws SQLException {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COALESCE(MAX(id), 0) + 1 FROM companies")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void exec(String sql) throws Exception {
        try (Connection connection = connection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(TestPostgres.urlFor(DB_NAME), TestPostgres.username, TestPostgres.password);
    }
}
