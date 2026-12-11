package com.pcb.leadintelligence.backup.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * POST /api/v1/backups 请求体（note 可选）。
 */
@Schema(description = "发起备份")
public record BackupStartRequest(
        @Schema(description = "发起人备注（可选）") String note) {
}
