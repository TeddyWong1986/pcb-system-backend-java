package com.pcb.leadintelligence.backup.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.backup.domain.BackupJob;
import com.pcb.leadintelligence.backup.service.BackupService;
import com.pcb.leadintelligence.backup.web.dto.BackupRecord;
import com.pcb.leadintelligence.backup.web.dto.BackupStartRequest;
import com.pcb.leadintelligence.backup.web.dto.BackupsView;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 备份端点（API-17.03）。
 *
 * <p>返回结构对齐 front-vue 的 {@code settingsApi.listBackups()/startBackup()} 调用合同
 * （front-vue/src/api/modules/settings.ts + src/types/settings.ts）：
 * <ul>
 *   <li>GET  /api/v1/backups  → {@code { records[], lastSuccessful, schedule, retentionDays, target, simulated }}</li>
 *   <li>POST /api/v1/backups  → 同上结构（records 首条为本次 RUNNING 作业；并发触发返回 409）</li>
 * </ul>
 *
 * <p><b>恢复不是按钮</b>（BACKEND-DEPLOYMENT.md「恢复」段）：备份/恢复由运维在隔离环境执行，
 * 本端点只负责备份作业生命周期；恢复演练结果见 J18 验证与 docs/RECOVERY-DRILL.md。
 *
 * <p>安全：Owner 会话（{@link AuthenticatedOwner}）+ 写操作审计
 * （backup-start/completed/failed，audit_events entity_type='backup'）。
 */
@Tag(name = "backup", description = "备份作业（状态/租约/校验/审计/保留）")
@RestController
@RequestMapping("/api/v1/backups")
public class BackupController {

    private final BackupService backupService;

    public BackupController(BackupService backupService) {
        this.backupService = backupService;
    }

    /** 备份概览：Owner 作业历史 + 实例级部署元数据（前端轮询直到无 RUNNING）。 */
    @Operation(summary = "备份作业列表与部署元数据（轮询直到无 RUNNING）")
    @GetMapping
    public ApiResponse<BackupsView> list(AuthenticatedOwner owner) {
        return ApiResponse.success(backupService.view(owner.requireOwnerId()));
    }

    /** 发起手动备份；已有 RUNNING 作业返回 409 STATE_CONFLICT（并发触发得到明确结果）。 */
    @Operation(summary = "发起手动备份（异步执行；已有 RUNNING 返回 409）")
    @PostMapping
    public ApiResponse<BackupsView> start(@RequestBody(required = false) BackupStartRequest request,
                                          AuthenticatedOwner owner,
                                          HttpServletRequest httpRequest) {
        Long ownerId = owner.requireOwnerId();
        BackupJob job = backupService.start(ownerId, ownerId, httpRequest.getHeader("X-Request-Id"),
                request == null ? null : request.note());
        List<BackupRecord> records = List.of(BackupRecord.from(job, String.valueOf(ownerId)));
        return ApiResponse.success(
                new BackupsView(records, null, null, 0, null, false));
    }
}
