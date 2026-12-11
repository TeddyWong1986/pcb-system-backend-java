package com.pcb.leadintelligence.backup.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.BeanUtils;

import java.time.Instant;
import java.time.ZoneOffset;

/**
 * 备份记录（{@code front-vue/src/types/settings.ts BackupRecord}）。
 *
 * <p>字段名与 Vue 类型逐一对齐：{@code sizeMb} 由 {@code size_bytes} 换算，
 * {@code by} 是发起人的显示名或 id 字符串，{@code retentionDays} 参与保留策略展示。
 */
@Schema(description = "数据库备份记录（并发互斥、单实例租约、保留策略）")
public class BackupRecord {
    @Schema(description = "作业 id（展示用，形如 BK-0001）")
    private String id;
    @Schema(description = "SCHEDULED / MANUAL")
    private String type;
    @Schema(description = "开始时刻（epoch ms）")
    private long startedAt;
    @Schema(description = "结束时刻（epoch ms；RUNNING 时为 null）")
    private Long finishedAt;
    @Schema(description = "RUNNING / COMPLETED / FAILED")
    private String status;
    @Schema(description = "备份体积 MB")
    private Double sizeMb;
    @Schema(description = "错误摘要（已脱敏；COMPLETED 时为 null）")
    private String error;
    @Schema(description = "SHA-256 校验和")
    private String checksum;
    @Schema(description = "保留天数")
    private int retentionDays;
    @Schema(description = "发起人")
    private String by;
    @Schema(description = "发起人备注")
    private String note;

    public static BackupRecord from(com.pcb.leadintelligence.backup.domain.BackupJob job, String by) {
        BackupRecord record = new BackupRecord();
        BeanUtils.copyProperties(job, record);
        record.setId("BK-" + String.format("%04d", job.getId() % 10000));
        record.setStartedAt(job.getStartedAt() == null ? 0L
                : job.getStartedAt().toEpochMilli());
        record.setFinishedAt(job.getFinishedAt() == null ? null
                : job.getFinishedAt().toEpochMilli());
        record.setSizeMb(job.getSizeBytes() == null ? null
                : Math.round(job.getSizeBytes() / 1048576.0 * 10.0) / 10.0);
        record.setBy(by);
        record.setError(job.getError());
        record.setNote(job.getNote());
        return record;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public long getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(long startedAt) {
        this.startedAt = startedAt;
    }

    public Long getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Long finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Double getSizeMb() {
        return sizeMb;
    }

    public void setSizeMb(Double sizeMb) {
        this.sizeMb = sizeMb;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getChecksum() {
        return checksum;
    }

    public void setChecksum(String checksum) {
        this.checksum = checksum;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public String getBy() {
        return by;
    }

    public void setBy(String by) {
        this.by = by;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
