package com.pcb.leadintelligence.backup.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 备份作业配置（application.yml 的 {@code app.backup.*}）。
 *
 * <p>默认 target 在 E 盘（本机交付约束），生产由部署配置覆盖；{@code enabled=false}
 * 时 start 返回 503 SERVICE_UNAVAILABLE（备份失败不得假报成功，PRD §11）。
 */
@ConfigurationProperties(prefix = "app.backup")
public class BackupProperties {

    /** 是否启用真实 pg_dump 作业。 */
    private boolean enabled = true;

    /** 备份文件目录（每文件名 pcb-backup-<jobId>-<epochMs>.dump）。 */
    private String targetDir = "E:/AICache/pcb-backups";

    /** 每日计划展示文案（部署配置；不自行排程，排程由运维 Cron/调度器承担）。 */
    private String schedule = "每日 02:00（部署配置，运维调度器触发 POST /api/v1/backups）";

    /** 保留天数（超期文件与作业记录一并清理）。 */
    private int retentionDays = 30;

    /** pg_dump 可执行文件路径。 */
    private String pgDumpPath = "pg_dump";

    /** 单个作业最长运行时间（秒）。 */
    private int timeoutSeconds = 300;

    /** 租约秒数（崩溃残留作业的可接管窗口）。 */
    private int leaseSeconds = 30;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTargetDir() {
        return targetDir;
    }

    public void setTargetDir(String targetDir) {
        this.targetDir = targetDir;
    }

    public String getSchedule() {
        return schedule;
    }

    public void setSchedule(String schedule) {
        this.schedule = schedule;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public String getPgDumpPath() {
        return pgDumpPath;
    }

    public void setPgDumpPath(String pgDumpPath) {
        this.pgDumpPath = pgDumpPath;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public int getLeaseSeconds() {
        return leaseSeconds;
    }

    public void setLeaseSeconds(int leaseSeconds) {
        this.leaseSeconds = leaseSeconds;
    }
}
