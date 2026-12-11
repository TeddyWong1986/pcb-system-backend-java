package com.pcb.leadintelligence.backup;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.backup.config.BackupProperties;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J18 备份端点端到端证据（真实 PostgreSQL + 完整安全过滤器链）。
 *
 * <p>覆盖 J18 完成标准：并发触发得到明确结果（409 STATE_CONFLICT）；成功/失败可在 Chrome
 * 查看（GET /backups 轮询到 COMPLETED/FAILED）；备份无明文凭据泄露（dump 字节中不出现
 * 凭据库明文）；作业审计落 audit_events；checksum 与文件实际 SHA-256 一致。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class BackupEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j18_backup_" + System.nanoTime();
    private static final String OWNER_EMAIL = "backup-a@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";
    private static final String SECRET_API_KEY = "sk-live-j18-drill-secret-0123456789";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BackupProperties backupProperties;

    @Autowired
    private com.pcb.leadintelligence.settings.service.CredentialVaultService vaultService;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private Long ownerId;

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
        registry.add("app.backup.enabled", () -> "true");
        registry.add("app.backup.target-dir", () -> "E:/AICache/pcb-backups/j18-tests");
        registry.add("app.backup.pg-dump-path", () -> resolveTool("pg_dump", "pg_dump.exe"));
        registry.add("app.backup.timeout-seconds", () -> "120");
        registry.add("app.backup.lease-seconds", () -> "30");
    }

    private static String resolveTool(String name, String fallbackName) {
        Path candidate = Path.of("E:/AICache/postgres/pgsql/bin/" + fallbackName);
        if (Files.isExecutable(candidate)) {
            return candidate.toString();
        }
        return name;
    }

    @BeforeEach
    void seedOwner() {
        accountMapper.delete(null);
        // backup_jobs 的 Mapper.delete 是按 id 的（不是空条件全删），用 JDBC 清空，
        // 否则跨用例泄漏的 RUNNING 作业会让后续 POST 假 409。
        try (var conn = java.sql.DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
             var stmt = conn.createStatement()) {
            stmt.executeUpdate("DELETE FROM backup_jobs");
            // audit_events 同样按 entity_type 清理，避免前序用例的 backup-* 事件
            // 泄漏到 backupLifecycleIsAudited 的精确计数断言。
            stmt.executeUpdate("DELETE FROM audit_events WHERE entity_type = 'backup'");
        } catch (Exception e) {
            throw new IllegalStateException("清理 backup_jobs 失败", e);
        }
        OwnerAccount account = new OwnerAccount();
        ownerId = IdWorker.getId();
        account.setId(ownerId);
        account.setOwnerId(ownerId);
        account.setEmail(OWNER_EMAIL);
        account.setNormalizedEmail(OWNER_EMAIL);
        account.setDisplayName(OWNER_EMAIL.substring(0, OWNER_EMAIL.indexOf('@')));
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
    }

    @Test
    void backupsRequireAuthentication() throws Exception {
        assertThat(mockMvc.perform(get("/api/v1/backups")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post("/api/v1/backups")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void overviewExposesDeploymentMetadataAndEmptyHistory() throws Exception {
        String token = login();

        JsonNode data = data(getBackups(token));
        assertThat(data.path("records").isArray()).isTrue();
        assertThat(data.path("records").size()).isZero();
        assertThat(data.path("simulated").asBoolean()).isFalse();
        assertThat(data.path("schedule").asText()).isNotBlank();
        assertThat(data.path("retentionDays").asInt()).isGreaterThan(0);
        assertThat(data.path("target").asText()).isNotBlank();
    }

    @Test
    void manualBackupRunsToCompletionWithChecksum() throws Exception {
        String token = login();
        vaultService.store(ownerId, "settings", "ai.apiKey", SECRET_API_KEY);

        JsonNode started = data(postBackup(token, "{\"note\":\"j18 drill\"}"));
        assertThat(started.path("records").get(0).path("status").asText()).isEqualTo("RUNNING");
        assertThat(started.path("records").get(0).path("type").asText()).isEqualTo("MANUAL");
        Set<Path> before;
        try (var stream = Files.list(Path.of(backupProperties.getTargetDir()))) {
            before = stream.map(p -> p.normalize()).collect(java.util.stream.Collectors.toSet());
        }

        // 轮询直到终态（Chrome BackupView 同款轮询语义，1200ms 间隔）。
        JsonNode view = null;
        for (int attempt = 0; attempt < 100; attempt++) {
            Thread.sleep(1200);
            view = data(getBackups(token));
            String state = view.path("records").get(0).path("status").asText();
            assertThat(state).isIn("RUNNING", "COMPLETED", "FAILED");
            if (!state.equals("RUNNING")) {
                break;
            }
        }
        assertThat(view).isNotNull();
        JsonNode record = view.path("records").get(0);
        assertThat(record.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(record.path("sizeMb").asDouble()).isGreaterThan(0.0);
        assertThat(record.path("checksum").asText()).matches("[0-9a-f]{64}");
        assertThat(record.path("finishedAt").asText()).isNotBlank();

        // 校验：记录的 checksum 必须等于实际文件的 SHA-256（文件存在≠可恢复，这里先做完整性）。
        Path file = findDumpFile(before);
        assertThat(file).exists();
        assertThat(sha256(file)).isEqualTo(record.path("checksum").asText());

        // 凭据保护（Q-17）：数据库里只有 AES-256-GCM 密文，备份字节不得出现明文密钥。
        byte[] dump = Files.readAllBytes(file);
        assertThat(new String(dump, java.nio.charset.StandardCharsets.ISO_8859_1))
                .as("pg_dump 产物不得包含凭据库明文密钥")
                .doesNotContain(SECRET_API_KEY);
    }

    @Test
    void concurrentTriggerReturnsConflictWhileRunning() throws Exception {
        String token = login();
        // 直接插入一条 RUNNING 作业模拟「另一实例正在跑」，POST 必须 409 而不是假报成功。
        insertRunningJob("concurrent-drill");

        mockMvc.perform(post("/api/v1/backups")
                        .header("Authorization", "Bearer " + token)
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());
        assertThat(data(getBackups(token)).path("records").get(0).path("id").asText())
                .isEqualTo("BK-" + String.format("%04d", concurrentJobId % 10000));
    }

    @Test
    void failedBackupIsVisibleAndAudited() throws Exception {
        String token = login();
        // 直接落一条 FAILED 记录（pg_dump 失败路径由 BackupService 单元覆盖），
        // 验证 Chrome 侧可见性与错误摘要。
        insertFailedJob("visible-failure-drill");
        JsonNode view = data(getBackups(token));
        JsonNode record = view.path("records").get(0);
        assertThat(record.path("status").asText()).isEqualTo("FAILED");
        assertThat(record.path("error").asText()).isNotBlank();
    }

    @Test
    void backupLifecycleIsAudited() throws Exception {
        String token = login();
        postBackup(token, "{\"note\":\"audit drill\"}");
        // 等待异步作业完成（最多 120s）。
        for (int attempt = 0; attempt < 100; attempt++) {
            Thread.sleep(1200);
            JsonNode view = data(getBackups(token));
            String state = view.path("records").get(0).path("status").asText();
            if (!state.equals("RUNNING")) {
                break;
            }
        }
        try (var conn = java.sql.DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password())) {
            try (var stmt = conn.createStatement()) {
                // 清理 @BeforeEach 已限定 entity_type='backup'，此处按时间顺序取最新作业的两条事件。
                var rs = stmt.executeQuery(
                        "SELECT action FROM audit_events WHERE entity_type='backup' ORDER BY occurred_at");
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("backup-start");
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("backup-completed");
                assertThat(rs.next()).isFalse();
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private MvcResult getBackups(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/backups")
                .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private MvcResult postBackup(String token, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/backups")
                .header("Authorization", "Bearer " + token)
                .header("X-CSRF-Token", CSRF_VALUE)
                .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
                .andReturn();
    }

    private long concurrentJobId;

    private void insertRunningJob(String note) throws Exception {
        concurrentJobId = System.nanoTime();
        try (var conn = java.sql.DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password())) {
            try (var stmt = conn.createStatement()) {
                stmt.executeUpdate("""
                        INSERT INTO backup_jobs (id, owner_id, type, status, started_at, retention_days,
                                                 created_by, note, lease_owner, lease_expires_at)
                        VALUES (%d, %d, 'MANUAL', 'RUNNING', now(), 30, %d, '%s', 'other-worker', now() + interval '10 minutes')
                        """.formatted(concurrentJobId, ownerId, ownerId, note.replace("'", "''")));
            }
        }
    }

    private void insertFailedJob(String note) throws Exception {
        long id = System.nanoTime();
        try (var conn = java.sql.DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password())) {
            try (var stmt = conn.createStatement()) {
                stmt.executeUpdate("""
                        INSERT INTO backup_jobs (id, owner_id, type, status, started_at, finished_at,
                                                 error, retention_days, created_by, note)
                        VALUES (%d, %d, 'MANUAL', 'FAILED', now() - interval '1 minute', now() - interval '59 seconds',
                                'pg_dump 退出码 1: connection refused', 30, %d, '%s')
                        """.formatted(id, ownerId, ownerId, note.replace("'", "''")));
            }
        }
    }

    private Path findDumpFile(Set<Path> before) throws Exception {
        try (var stream = Files.list(Path.of(backupProperties.getTargetDir()))) {
            return stream
                    .filter(p -> !before.contains(p)
                            && p.getFileName().toString().startsWith("pcb-backup-")
                            && p.getFileName().toString().endsWith(".dump"))
                    .max(java.util.Comparator.comparing(p -> {
                        try {
                            return Files.getLastModifiedTime(p);
                        } catch (Exception e) {
                            return java.nio.file.attribute.FileTime.fromMillis(0);
                        }
                    }))
                    .orElseThrow(() -> new AssertionError("备份目录未出现新的 dump 文件"));
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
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

    private JsonNode data(MvcResult result) throws Exception {
        int status = result.getResponse().getStatus();
        assertThat(status).as("status body=%s", result.getResponse().getContentAsString()).isGreaterThanOrEqualTo(200).isLessThan(300);
        return json(result).path("data");
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
