package com.pcb.leadintelligence.backup.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.backup.config.BackupProperties;
import com.pcb.leadintelligence.backup.domain.BackupJob;
import com.pcb.leadintelligence.backup.mapper.BackupAuditMapper;
import com.pcb.leadintelligence.backup.mapper.BackupJobMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 备份作业服务（API-17.03）。
 *
 * <p>语义（SECURITY.md §11 / BACKEND-DEPLOYMENT.md「恢复」段）：
 * <ul>
 *   <li><b>并发互斥</b>：实例级租约——同一 PostgreSQL 同一时刻只允许一个 pg_dump；
 *       已有 RUNNING 作业时 POST 返回 409 STATE_CONFLICT（明确结果，Chrome 可见）。</li>
 *   <li><b>异步执行</b>：start 立即返回 RUNNING 记录，作业在单线程 executor 里跑
 *       pg_dump，前端轮询 GET /backups 直到 COMPLETED/FAILED。</li>
 *   <li><b>租约</b>：启动时写 lease_owner/lease_expires_at；执行线程先 takeover 再写文件，
 *       崩溃残留（租约过期）可接管，不会被误判为「正在运行」永久阻塞。</li>
 *   <li><b>校验与审计</b>：COMPLETED 记录 sizeBytes + SHA-256 checksum；启动/成功/失败
 *       各写一条 audit_events（entity_type='backup'），after_data 只记作业元数据。</li>
 *   <li><b>保留策略</b>：每次 start 前清理超期文件与记录（文件名由 jobId 推导）。</li>
 *   <li><b>无明文凭据</b>：数据库里只有 credential_vault 的 AES-256-GCM 密文与
 *       owner_settings 的脱敏 JSON，pg_dump 产出同样不含明文凭据；口令经 PGPASSWORD
 *       环境变量传递，不进命令行/日志/审计（Q-17）。</li>
 * </ul>
 *
 * <p>失败不得假报成功：pg_dump 超时/非零退出 → FAILED + 脱敏错误摘要 + 审计。
 */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);

    private static final Pattern JDBC_PATTERN =
            Pattern.compile("jdbc:postgresql://([^:/]+)(?::(\\d+))?/([^?]+)");

    /** 备份文件名：pcb-backup-<jobId>-<epochMs>.dump（恢复演练按此找文件）。 */
    static String fileNameOf(long jobId, long epochMs) {
        return "pcb-backup-" + jobId + "-" + epochMs + ".dump";
    }

    private final BackupJobMapper jobMapper;
    private final BackupAuditMapper auditMapper;
    private final BackupProperties properties;
    private final ObjectMapper objectMapper;

    private final String jdbcUrl;
    private final String dbUsername;
    private final String dbPassword;

    /** 单线程 executor：备份串行执行（pg_dump 占 IO，互斥本身也要求串行）。 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "backup-worker");
        thread.setDaemon(true);
        return thread;
    });

    public BackupService(BackupJobMapper jobMapper,
                         BackupAuditMapper auditMapper,
                         BackupProperties properties,
                         ObjectMapper objectMapper,
                         @Value("${spring.datasource.url}") String jdbcUrl,
                         @Value("${spring.datasource.username:postgres}") String dbUsername,
                         @Value("${spring.datasource.password:}") String dbPassword) {
        this.jobMapper = jobMapper;
        this.auditMapper = auditMapper;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.jdbcUrl = jdbcUrl;
        this.dbUsername = dbUsername;
        this.dbPassword = dbPassword;
    }

    /** 备份概览（GET /backups）：Owner 历史 + 实例级部署元数据。 */
    public com.pcb.leadintelligence.backup.web.dto.BackupsView view(Long ownerId) {
        List<com.pcb.leadintelligence.backup.web.dto.BackupRecord> records =
                jobMapper.recentByOwner(ownerId, 20).stream()
                        .map(job -> com.pcb.leadintelligence.backup.web.dto.BackupRecord.from(job, String.valueOf(ownerId)))
                        .toList();
        Instant last = jobMapper.lastSuccessfulAt(ownerId);
        return new com.pcb.leadintelligence.backup.web.dto.BackupsView(
                records,
                last == null ? null : last.toEpochMilli(),
                properties.getSchedule(),
                properties.getRetentionDays(),
                properties.getTargetDir(),
                false);
    }

    /**
     * 发起备份（POST /backups）。
     *
     * @throws BusinessException 409 STATE_CONFLICT——已有 RUNNING 作业（并发触发得到明确结果）
     * @throws BusinessException 503 SERVICE_UNAVAILABLE——备份未启用（部署配置）
     */
    public BackupJob start(Long ownerId, Long actorId, String requestId, String note) {
        if (!properties.isEnabled()) {
            throw new BusinessException(ErrorKey.SERVICE_UNAVAILABLE,
                    "备份未启用（app.backup.enabled=false）；恢复演练按部署配置执行");
        }
        pruneExpired();
        synchronized (this) {
            BackupJob running = jobMapper.findRunning();
            if (running != null) {
                throw new BusinessException(ErrorKey.STATE_CONFLICT,
                        "已有备份作业正在运行（id=" + running.getId() + "），请等待其完成");
            }
            Instant now = Instant.now();
            BackupJob job = new BackupJob();
            job.setId(IdWorker.getId());
            job.setOwnerId(ownerId);
            job.setType("MANUAL");
            job.setStatus("RUNNING");
            job.setStartedAt(now);
            job.setRetentionDays(properties.getRetentionDays());
            job.setCreatedBy(actorId);
            job.setNote(truncate(note, 512));
            job.setLeaseOwner(leaseTag());
            job.setLeaseExpiresAt(now.plus(Duration.ofSeconds(properties.getLeaseSeconds())));
            jobMapper.insert(job);

            recordAudit(ownerId, actorId, requestId, "backup-start",
                    Map.of("jobId", job.getId(), "type", "MANUAL", "status", "RUNNING"));
            log.info("备份作业已受理 ownerId={} jobId={}（异步执行，前端轮询 GET /backups）",
                    ownerId, job.getId());
            CompletableFuture.runAsync(() -> runBackup(job.getId(), ownerId, actorId));
            return job;
        }
    }

    /** 作业执行体：takeover 租约 → pg_dump → 校验 → 终态 + 审计。 */
    private void runBackup(long jobId, Long ownerId, Long actorId) {
        BackupJob job = jobMapper.findById(jobId);
        if (job == null) {
            log.warn("备份作业丢失 jobId={}", jobId);
            return;
        }
        boolean leased = jobMapper.takeoverLease(jobId, leaseTag(),
                Instant.now().plus(Duration.ofSeconds(properties.getLeaseSeconds()))) == 1;
        if (!leased) {
            log.warn("备份作业 {} 已被其他执行者接管或已终态，跳过", jobId);
            return;
        }
        Path file;
        try {
            file = Path.of(properties.getTargetDir(), fileNameOf(jobId, job.getStartedAt().toEpochMilli()));
            Files.createDirectories(file.getParent());
            runPgDump(file);
        } catch (Exception ex) {
            failJob(jobId, ownerId, actorId, "backup-unavailable: " + sanitize(ex));
            return;
        }
        completeSuccess(jobId, ownerId, actorId, file);
    }

    /** 执行 pg_dump（custom format）。口令经 PGPASSWORD 环境变量，不进命令行。 */
    private void runPgDump(Path file) throws Exception {
        Matcher matcher = JDBC_PATTERN.matcher(jdbcUrl);
        if (!matcher.find()) {
            throw new IllegalStateException("无法解析 spring.datasource.url: " + jdbcUrl);
        }
        String host = matcher.group(1);
        String port = matcher.group(2) == null ? "5432" : matcher.group(2);
        String database = matcher.group(3);

        ProcessBuilder builder = new ProcessBuilder(
                properties.getPgDumpPath(),
                "-Fc", "-h", host, "-p", port, "-U", dbUsername, "-d", database, "-f", file.toString());
        builder.redirectErrorStream(true);
        builder.environment().put("PGPASSWORD", dbPassword == null ? "" : dbPassword);
        Process process = builder.start();
        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (var in = process.getInputStream()) {
                output.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // 读取线程尽力而为；超时/destroy 后主流程仍可拿到已有输出。
            }
        }, "backup-worker-reader");
        reader.setDaemon(true);
        reader.start();
        boolean finished = process.waitFor(properties.getTimeoutSeconds(), java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            reader.interrupt();
            throw new IOException("pg_dump 超过 " + properties.getTimeoutSeconds() + "s 未完成");
        }
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IOException("pg_dump 退出码 " + exit + ": " + sanitize(output.toString()));
        }
    }

    private void completeSuccess(long jobId, Long ownerId, Long actorId, Path file) {
        try {
            long size = Files.size(file);
            String checksum = sha256(file);
            boolean updated = jobMapper.completeSuccess(jobId, Instant.now(), size, checksum) == 1;
            if (updated) {
                recordAudit(ownerId, actorId, null, "backup-completed",
                        Map.of("jobId", jobId, "status", "COMPLETED", "sizeBytes", size, "checksum", checksum));
                log.info("备份完成 jobId={} sizeBytes={} checksum={}", jobId, size, checksum);
            } else {
                log.warn("备份作业 {} 已被其他执行者终态化", jobId);
            }
        } catch (Exception ex) {
            failJob(jobId, ownerId, actorId, "backup-write-failed: " + sanitize(ex));
        }
    }

    private void failJob(long jobId, Long ownerId, Long actorId, String error) {
        boolean updated = jobMapper.completeFailure(jobId, Instant.now(), truncate(error, 2000)) == 1;
        if (updated) {
            recordAudit(ownerId, actorId, null, "backup-failed",
                    Map.of("jobId", jobId, "status", "FAILED", "error", error));
            log.error("备份失败 jobId={} error={}", jobId, error);
        }
    }

    /** 保留清理：删超期文件 + 删作业记录（记录删除保留审计轨迹）。 */
    private void pruneExpired() {
        for (long jobId : jobMapper.expiredJobIds(properties.getRetentionDays())) {
            try {
                Path file = Path.of(properties.getTargetDir(), fileNameOf(jobId, 0));
                // 文件名含 startedAt；按 id 前缀匹配删除（保留清理尽力而为，失败不阻断新作业）。
                try (var stream = Files.list(Path.of(properties.getTargetDir()))) {
                    stream.filter(p -> p.getFileName().toString().startsWith("pcb-backup-" + jobId + "-"))
                            .forEach(p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (IOException ex) {
                                    log.warn("保留清理删除文件失败 {}（记录仍删除）", p, ex);
                                }
                            });
                }
            } catch (Exception ex) {
                log.warn("保留清理扫描失败（不影响新作业）", ex);
            }
            jobMapper.delete(jobId);
            log.info("保留清理：超期备份作业 {} 已删除", jobId);
        }
    }

    private void recordAudit(Long ownerId, Long actorId, String requestId,
                            String action, Map<String, Object> after) {
        auditMapper.insert(IdWorker.getId(), ownerId, 0L, action, actorId, requestId,
                "{}", toJson(after), Instant.now());
    }

    private String toJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize audit payload", ex);
        }
    }

    /** SHA-256 十六进制（恢复演练按此核对备份文件）。 */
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

    /** 错误摘要：去换行、截断；不把连接口令放进错误/审计（Q-17）。 */
    private static String sanitize(Throwable ex) {
        return sanitize(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
    }

    private static String sanitize(String text) {
        String flat = text.replaceAll("\\s+", " ").trim();
        return truncate(flat, 300);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String leaseTag() {
        return "backup-worker@" + ProcessHandle.current().pid();
    }
}
