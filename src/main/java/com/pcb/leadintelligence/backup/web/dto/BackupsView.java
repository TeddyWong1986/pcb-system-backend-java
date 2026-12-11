package com.pcb.leadintelligence.backup.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * GET /api/v1/backups 响应（{@code front-vue/src/types/settings.ts BackupsView}）。
 *
 * <p>{@code schedule}/{@code target}/{@code retentionDays} 是实例级部署元数据
 * （单一部署一个 Owner），{@code records} 按 Owner 过滤；{@code simulated=false}：
 * J18 起备份是真实 pg_dump 作业，不再是原型模拟。
 */
@Schema(description = "备份概览（作业历史 + 实例级部署元数据）")
public record BackupsView(
        @Schema(description = "作业记录（新→旧）") List<BackupRecord> records,
        @Schema(description = "最近成功备份时刻（epoch ms）") Long lastSuccessful,
        @Schema(description = "每日计划（部署配置）") String schedule,
        @Schema(description = "保留天数") int retentionDays,
        @Schema(description = "备份目标目录") String target,
        @Schema(description = "是否为模拟数据") boolean simulated) {
}
