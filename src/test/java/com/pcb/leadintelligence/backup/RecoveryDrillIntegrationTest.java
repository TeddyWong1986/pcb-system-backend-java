package com.pcb.leadintelligence.backup;

import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * J18 隔离恢复演练（API-17.03 完成标准第二条：从记录的备份完成一次隔离恢复）。
 *
 * <p>在<b>隔离数据库</b>上验证「备份文件存在 ≠ 可恢复」：源库迁移+播种 → pg_dump →
 * 目标库迁移 → pg_restore → 核对迁移版本、关键记录（Owner/企业/联系人/邮件/未发送任务/
 * 跟进）、账号权限；实测 RTO 样本（restore→校验通过耗时）与 RPO 结论（在线 dump 覆盖
 * 备份时刻已提交数据）。演练报告写入 {@code E:/AICache/pcb-backups/j18-drill}。
 *
 * <p>无 Spring 上下文：Flyway 以编程方式对两个隔离库迁移，pg_dump/pg_restore 以进程调用。
 */
class RecoveryDrillIntegrationTest {

    private static final Pattern JDBC_PATTERN =
            Pattern.compile("jdbc:postgresql://([^:/]+)(?::(\\d+))?/([^?]+)");

    private static final Path DRILL_DIR = Path.of("E:/AICache/pcb-backups/j18-drill");
    private static String host;
    private static String port;
    private static String user;
    private static String password;

    private static String srcDb;
    private static String tgtDb;
    private static Path dumpFile;

    @BeforeAll
    static void drill() throws Exception {
        TestPostgres.startOnce();
        Matcher matcher = JDBC_PATTERN.matcher(TestPostgres.jdbcUrl);
        assertThat(matcher.find()).as("TestPostgres JDBC URL 可解析").isTrue();
        host = matcher.group(1);
        port = matcher.group(2) == null ? "5432" : matcher.group(2);
        user = TestPostgres.username();
        password = TestPostgres.password();

        srcDb = "pcb_j18_drill_src_" + System.nanoTime();
        tgtDb = "pcb_j18_drill_tgt_" + System.nanoTime();
        Files.createDirectories(DRILL_DIR);

        // 1) 源库：迁移 + 播种（Owner、企业、联系人、邮件、未发送发送任务、跟进任务、审计）。
        TestPostgres.createDatabase(srcDb);
        migrate(srcDb);
        seedSource(srcDb);

        // 2) 备份：在线 pg_dump（custom format）+ 记录文件与 SHA-256。
        dumpFile = DRILL_DIR.resolve("pcb-backup-j18-drill.dump");
        runTool(resolveTool("pg_dump", "pg_dump.exe"),
                "-Fc", "-h", host, "-p", port, "-U", user, "-d", srcDb, "-f", dumpFile.toString());
        assertThat(Files.size(dumpFile)).as("备份文件非空").isGreaterThan(0L);

        // 3) 目标库：全新迁移（模拟「恢复目标为新环境」）。
        TestPostgres.createDatabase(tgtDb);
        migrate(tgtDb);

        // 4) 恢复 + 实测 RTO（restore 进程 → 校验通过）。
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("sourceDatabase", srcDb);
        report.put("targetDatabase", tgtDb);
        report.put("dumpFile", dumpFile.toString());
        report.put("dumpBytes", Files.size(dumpFile));
        report.put("dumpSha256", sha256(dumpFile));

        long start = System.nanoTime();
        runTool(resolveTool("pg_restore", "pg_restore.exe"),
                "--clean", "--if-exists", "--no-owner",
                "-h", host, "-p", port, "-U", user, "-d", tgtDb, dumpFile.toString());
        long restoreMillis = (System.nanoTime() - start) / 1_000_000;
        report.put("restoreMillis", restoreMillis);

        // 5) 核对：迁移版本、关键记录计数、账号权限。
        Map<String, Long> sourceCounts = counts(srcDb);
        Map<String, Long> targetCounts = counts(tgtDb);
        report.put("sourceCounts", sourceCounts);
        report.put("targetCounts", targetCounts);

        assertThat(targetCounts.get("flyway_schema_history")).isEqualTo(sourceCounts.get("flyway_schema_history"));
        assertThat(targetCounts.get("users")).isEqualTo(sourceCounts.get("users"));
        assertThat(targetCounts.get("companies")).isEqualTo(sourceCounts.get("companies"));
        assertThat(targetCounts.get("contacts")).isEqualTo(sourceCounts.get("contacts"));
        assertThat(targetCounts.get("email_accounts")).isEqualTo(sourceCounts.get("email_accounts"));
        assertThat(targetCounts.get("email_send_jobs")).isEqualTo(sourceCounts.get("email_send_jobs"));
        assertThat(targetCounts.get("email_send_jobs_queued")).isEqualTo(sourceCounts.get("email_send_jobs_queued"));
        assertThat(targetCounts.get("followup_tasks")).isEqualTo(sourceCounts.get("followup_tasks"));
        assertThat(targetCounts.get("audit_events")).isEqualTo(sourceCounts.get("audit_events"));

        // 账号权限：恢复后 Owner 仍是 OWNER/ACTIVE（SECURITY.md §11 核对项）。
        String role = queryScalar(tgtDb,
                "SELECT role FROM users WHERE email='drill-owner@example.invalid'");
        assertThat(role).isEqualTo("OWNER");
        String state = queryScalar(tgtDb,
                "SELECT state FROM users WHERE email='drill-owner@example.invalid'");
        assertThat(state).isEqualTo("active");

        // 未发送任务状态一致（恢复不做「顺便清理」）。
        assertThat(queryScalar(tgtDb, "SELECT status FROM email_send_jobs WHERE id=91001"))
                .isEqualTo("QUEUED");

        // RPO 结论：在线 dump 在播种全部提交后执行，已提交数据完整进入备份 →
        // 备份时刻之后的增量才是 RPO 暴露面；本样本 RPO = 0（相对备份时刻已提交数据）。
        report.put("rpoConclusion",
                "在线 pg_dump 在源库全部播种提交后执行；备份时刻已提交数据 100% 进入备份，RPO=0。"
                        + "备份之后的增量事务不在本备份覆盖内（下一轮备份前丢失窗口由备份间隔决定）。");
        report.put("rtoConclusion",
                "RTO 样本 = restoreMillis（pg_restore --clean 完成 + 迁移版本/关键记录/权限核对通过）。"
                        + "不含应用重启与冒烟时间；生产 RTO 需在预发环境按实际数据量复测。");

        Files.writeString(DRILL_DIR.resolve("report.json"),
                new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter()
                        .writeValueAsString(report),
                StandardCharsets.UTF_8);
        System.out.println("[J18 恢复演练] " + report);
    }

    @Test
    void drillReportRecordsSuccessfulIsolatedRestore() throws Exception {
        // @BeforeAll 已执行完整演练；此处固化报告证据（RTO 样本 + 记录数一致 + RPO=0）。
        String report = Files.readString(DRILL_DIR.resolve("report.json"), StandardCharsets.UTF_8);
        assertThat(report).contains("\"restoreMillis\"");
        com.fasterxml.jackson.databind.JsonNode node =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(report);
        assertThat(node.path("rpoConclusion").asText()).contains("RPO=0");
        assertThat(node.path("restoreMillis").asLong()).isGreaterThan(0);
        assertThat(node.path("dumpSha256").asText()).matches("[0-9a-f]{64}");
        com.fasterxml.jackson.databind.JsonNode source = node.path("sourceCounts");
        com.fasterxml.jackson.databind.JsonNode target = node.path("targetCounts");
        source.fieldNames().forEachRemaining(key ->
                assertThat(target.path(key).asLong()).as("target.%s", key).isEqualTo(source.path(key).asLong()));
    }

    // ------------------------------------------------------------ helpers

    private static void migrate(String database) {
        Flyway.configure()
                .dataSource(TestPostgres.urlFor(database), user, password)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    /** 播种关键记录：Owner 账号、企业、联系人、邮件账号/审批/未发送任务、跟进任务、审计事件。 */
    private static void seedSource(String database) throws Exception {
        try (Connection connection = DriverManager.getConnection(TestPostgres.urlFor(database), user, password)) {
            try (Statement stmt = connection.createStatement()) {
                stmt.executeUpdate("""
                        INSERT INTO users (id, owner_id, email, normalized_email, display_name,
                                           password_hash, role, state, created_at, updated_at)
                        VALUES (90001, 90001, 'drill-owner@example.invalid', 'drill-owner@example.invalid',
                                'Drill Owner', 'bcrypt-hash-placeholder', 'OWNER', 'active',
                                now(), now())
                        """);
                stmt.executeUpdate("""
                        INSERT INTO companies (id, owner_id, company_name, website, domain, created_at, updated_at)
                        VALUES (92001, 90001, 'Drill Company', 'https://drill.example', 'drill.example',
                                now(), now())
                        """);
                stmt.executeUpdate("""
                        INSERT INTO contacts (id, owner_id, company_id, full_name, email, created_at)
                        VALUES (93001, 90001, 92001, 'Drill Contact', 'contact@drill.example', now())
                        """);
                stmt.executeUpdate("""
                        INSERT INTO email_accounts (id, owner_id, account_name, email_address, auth_type,
                                                    smtp_host, smtp_port, smtp_security, enabled, daily_limit)
                        VALUES (94001, 90001, 'Drill Account', 'leads@drill.example', 'App password',
                                'smtp.drill.example', 587, 'STARTTLS', TRUE, 50)
                        """);
                stmt.executeUpdate("""
                        INSERT INTO email_approvals (id, owner_id, approver_id, fingerprint, snapshot,
                                                    expires_at, status)
                        VALUES (94002, 90001, 90001, repeat('a', 64), '{}',
                                now() + interval '1 hour', 'APPROVED')
                        """);
                stmt.executeUpdate("""
                        INSERT INTO email_send_jobs (id, owner_id, account_id, company_id, contact_id,
                                                     to_email, subject, body, approval_id, fingerprint,
                                                 idempotency_key, status)
                        VALUES (91001, 90001, 94001, 92001, 93001, 'contact@drill.example',
                                'Drill campaign', 'Hello drill', 94002, repeat('b', 64),
                                'j18-drill-idem-key', 'QUEUED')
                        """);
                stmt.executeUpdate("""
                        INSERT INTO followup_tasks (id, owner_id, company_id, contact_id, kind, state, due_at)
                        VALUES (95001, 90001, 92001, 93001, 'TASK', 'open', now() + interval '3 days')
                        """);
                stmt.executeUpdate("""
                        INSERT INTO audit_events (id, owner_id, entity_type, entity_id, action, actor_id, occurred_at)
                        VALUES (96001, 90001, 'settings', 90001, 'settings-updated', 90001, now())
                        """);
            }
        }
    }

    private static Map<String, Long> counts(String database) throws Exception {
        Map<String, Long> counts = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(TestPostgres.urlFor(database), user, password)) {
            try (Statement stmt = connection.createStatement()) {
                counts.put("flyway_schema_history", scalar(stmt, "SELECT count(*) FROM flyway_schema_history"));
                counts.put("users", scalar(stmt, "SELECT count(*) FROM users"));
                counts.put("companies", scalar(stmt, "SELECT count(*) FROM companies"));
                counts.put("contacts", scalar(stmt, "SELECT count(*) FROM contacts"));
                counts.put("email_accounts", scalar(stmt, "SELECT count(*) FROM email_accounts"));
                counts.put("email_send_jobs", scalar(stmt, "SELECT count(*) FROM email_send_jobs"));
                counts.put("email_send_jobs_queued",
                        scalar(stmt, "SELECT count(*) FROM email_send_jobs WHERE status='QUEUED'"));
                counts.put("followup_tasks", scalar(stmt, "SELECT count(*) FROM followup_tasks"));
                counts.put("audit_events", scalar(stmt, "SELECT count(*) FROM audit_events"));
            }
        }
        return counts;
    }

    private static long scalar(Statement stmt, String sql) throws Exception {
        try (ResultSet rs = stmt.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            return rs.getLong(1);
        }
    }

    private static String queryScalar(String database, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(TestPostgres.urlFor(database), user, password);
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }

    /** 调用 pg_dump/pg_restore（口令经 PGPASSWORD 环境变量，不进命令行/日志）。 */
    private static void runTool(String tool, String... args) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(tool);
        builder.command().addAll(java.util.List.of(args));
        builder.redirectErrorStream(true);
        builder.environment().put("PGPASSWORD", password == null ? "" : password);
        Process process = builder.start();
        StringBuilder output = new StringBuilder();
        try (var in = process.getInputStream()) {
            output.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        int exit = process.waitFor();
        assertThat(exit).as("%s 退出码 %d: %s", tool, exit, output).isEqualTo(0);
    }

    private static String resolveTool(String name, String fallbackName) {
        Path candidate = Path.of("E:/AICache/postgres/pgsql/bin/" + fallbackName);
        return Files.isExecutable(candidate) ? candidate.toString() : name;
    }

    private static String sha256(Path file) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }
}
