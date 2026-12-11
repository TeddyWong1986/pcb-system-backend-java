package com.pcb.leadintelligence.settings.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.web.ApiErrorResponse;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.settings.service.SettingsService;
import com.pcb.leadintelligence.settings.service.SettingsService.AiPatch;
import com.pcb.leadintelligence.settings.service.SettingsService.FollowupPatch;
import com.pcb.leadintelligence.settings.service.SettingsService.StaleVersionException;
import com.pcb.leadintelligence.settings.web.dto.AiSaveRequest;
import com.pcb.leadintelligence.settings.web.dto.GeneralSaveRequest;
import com.pcb.leadintelligence.settings.web.dto.FollowupSaveRequest;
import com.pcb.leadintelligence.settings.web.dto.SettingsSaveResult;
import com.pcb.leadintelligence.settings.web.dto.SettingsView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 设置端点（API-CONTRACT「设置」）。Owner 归属只从 JWT 的 {@code oid} 声明取
 * （{@link AuthenticatedOwner}），跨 Owner 访问天然被拒。
 *
 * <p>分节保存对齐 Vue 适配器（{@code settings.ts}）：{@code PUT /settings/general|followup|ai}，
 * {@code version} 不匹配 → 409 STALE_VERSION；跟进节携带 {@code requireApproval*:false}
 * → 422（PRD §11 审批不可关闭）。{@code apiKey} 只写：非空保存，null/空不动已存凭据；
 * 响应里只有脱敏 hint（{@code ••••1234}）。
 */
@Tag(name = "settings", description = "Owner 设置与凭据保护")
@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {

    private final SettingsService settingsService;

    public SettingsController(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @Operation(summary = "读取 Owner 设置（凭据只返回脱敏 hint；能力状态与历史）")
    @GetMapping
    public ApiResponse<SettingsView> get(AuthenticatedOwner owner) {
        return ApiResponse.success(settingsService.view(owner.requireOwnerId()));
    }

    @Operation(summary = "保存通用设置节（乐观锁）")
    @PutMapping("/general")
    public ApiResponse<SettingsView> saveGeneral(AuthenticatedOwner owner,
                                                @Valid @RequestBody GeneralSaveRequest request,
                                                HttpServletRequest httpRequest) {
        settingsService.saveGeneral(owner.requireOwnerId(), owner.requireUserId(),
                requestId(httpRequest), request.productName(), request.version());
        return ApiResponse.success(settingsService.view(owner.requireOwnerId()));
    }

    @Operation(summary = "保存跟进设置节（乐观锁；审批开关锁定为 true）")
    @PutMapping("/followup")
    public ApiResponse<SettingsSaveResult> saveFollowup(AuthenticatedOwner owner,
                                                      @Valid @RequestBody FollowupSaveRequest request,
                                                      HttpServletRequest httpRequest) {
        if (request.requireApprovalTemplates() != null && !request.requireApprovalTemplates()
                || request.requireApprovalAI() != null && !request.requireApprovalAI()) {
            // PRD §11：人工审批不可关闭。
            throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                    "requireApprovalTemplates/requireApprovalAI 不可关闭（PRD §11）");
        }
        FollowupPatch patch = new FollowupPatch(request.defaultIntervalDays(),
                request.defaultDailyLimit(), request.autoCreateTasks(),
                request.workingHours().start(), request.workingHours().end(),
                request.workingHours().timezone(), request.workingHours().days());
        var saved = settingsService.saveFollowup(owner.requireOwnerId(), owner.requireUserId(),
                requestId(httpRequest), patch, request.version());
        return ApiResponse.success(toSaveResult(saved, List.of("defaultIntervalDays", "defaultDailyLimit",
                "workingHours", "autoCreateTasks")));
    }

    @Operation(summary = "保存 AI 设置节（乐观锁；apiKey 只写不回显；DEMO_FIXTURE 免密钥）")
    @PutMapping("/ai")
    public ApiResponse<SettingsSaveResult> saveAi(AuthenticatedOwner owner,
                                                 @Valid @RequestBody AiSaveRequest request,
                                                 HttpServletRequest httpRequest) {
        validateAiRequest(request);
        AiPatch patch = new AiPatch(request.provider(), request.baseUrl(), request.apiKey(),
                request.model(), request.temperature(), request.maxTokens(), request.maxDailyRuns());
        var saved = settingsService.saveAi(owner.requireOwnerId(), owner.requireUserId(),
                requestId(httpRequest), patch, request.version());
        List<String> changed = new java.util.ArrayList<>(List.of("provider", "baseUrl", "model", "temperature",
                "maxTokens", "maxDailyRuns"));
        if (request.apiKey() != null && !request.apiKey().isBlank()) {
            changed.add("apiKeyRotated");
        }
        return ApiResponse.success(toSaveResult(saved, changed));
    }

    @Operation(summary = "AI 连接测试（真实探测：CONNECTED/AUTH_FAILED/TIMEOUT/UNREACHABLE/NOT_CONFIGURED）")
    @PostMapping("/ai/test")
    public ApiResponse<SettingsView.AiTestResult> testAi(AuthenticatedOwner owner, HttpServletRequest httpRequest) {
        return ApiResponse.success(settingsService.testAi(owner.requireOwnerId(), owner.requireUserId(),
                requestId(httpRequest)));
    }

    /** 供应商枚举与数值范围是契约的一部分：未知值直接 422，而不是落到「有配置但不工作」。 */
    private void validateAiRequest(AiSaveRequest request) {
        ErrorDetails.Builder details = ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name());
        boolean invalid = false;
        if (!List.of("NONE", "DEMO_FIXTURE", "OPENAI_COMPATIBLE", "AZURE_OPENAI", "OTHER")
                .contains(request.provider())) {
            details.fieldError("provider", FieldErrorItem.INVALID_VALUE, "供应商不受支持");
            invalid = true;
        }
        if (request.temperature() < 0 || request.temperature() > 1) {
            details.fieldError("temperature", FieldErrorItem.OUT_OF_RANGE, "temperature 必须在 0～1 之间");
            invalid = true;
        }
        if (request.maxTokens() < 128 || request.maxTokens() > 8192) {
            details.fieldError("maxTokens", FieldErrorItem.OUT_OF_RANGE, "maxTokens 必须在 128～8192 之间");
            invalid = true;
        }
        if (request.maxDailyRuns() < 1 || request.maxDailyRuns() > 500) {
            details.fieldError("maxDailyRuns", FieldErrorItem.OUT_OF_RANGE, "maxDailyRuns 必须在 1～500 之间");
            invalid = true;
        }
        if (invalid) {
            throw BusinessException.validation(details.build(), "AI 设置校验失败");
        }
    }

    @Operation(summary = "能力状态（AI 就绪度，驱动 UI 禁用态）")
    @GetMapping("/capabilities")
    public ApiResponse<List<SettingsView.CapabilityState>> capabilities(AuthenticatedOwner owner) {
        return ApiResponse.success(settingsService.capabilityStates(owner.requireOwnerId()));
    }

    private SettingsSaveResult toSaveResult(
            com.pcb.leadintelligence.settings.domain.OwnerSetting saved, List<String> changed) {
        SettingsView view = settingsService.view(saved.getOwnerId());
        return new SettingsSaveResult(view.version(), view.general(), view.followup(),
                view.ai(), view.history(), view.capabilityStates(), changed);
    }

    /** 乐观锁冲突 → 409 STALE_VERSION（带当前版本，客户端刷新后重试）。 */
    @ExceptionHandler(SettingsService.StaleVersionException.class)
    public ResponseEntity<ApiErrorResponse> staleVersion(SettingsService.StaleVersionException ex) {
        ErrorDetails details = ErrorDetails.builder("STALE_VERSION")
                .put("currentVersion", ex.currentVersion())
                .build();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(409, "设置已被他人修改，请刷新后重试", details));
    }

    private String requestId(HttpServletRequest request) {
        Object requestId = request.getAttribute("requestId");
        return requestId == null ? null : String.valueOf(requestId);
    }
}
