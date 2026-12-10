package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPreviewRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPreviewResult;
import com.pcb.leadintelligence.email.service.EmailPreviewService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 邮件预览 API（J13，API-10.02/10.03）：渲染变量并冻结指纹。
 *
 * <p>预览有效期 {@code expires_at = now + PREVIEW_TTL}；发送时后端重算指纹与快照比对，
 * 不一致即 STATE_CONFLICT（内容/账号/模板版本已变 → 废弃审批，须重新预览并批准）。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "邮件预览与预检", description = "API-10.02/10.03 预览、预检、人工批准")
public class EmailPreviewController {

    private final EmailPreviewService previewService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailPreviewController(EmailPreviewService previewService, AuthenticatedOwner authenticatedOwner) {
        this.previewService = previewService;
        this.authenticatedOwner = authenticatedOwner;
    }

    /**
     * 契约路径 {@code /emails/preview}（API-CONTRACT.md 邮件受理、ENDPOINT-INVENTORY.md）与
     * {@code /email-previews} 并存：前端 email.ts 按契约调用 /emails/preview，后端实现曾用
     * /email-previews，两个路径都保留以免契约与实现分叉。
     */
    @PostMapping({"/email-previews", "/emails/preview"})
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "预览（渲染变量 + 冻结指纹，15 分钟有效）")
    public ApiResponse<EmailPreviewResult> preview(@Valid @RequestBody EmailPreviewRequest request) {
        return ApiResponse.created(
                previewService.preview(authenticatedOwner.requireOwnerId(), request));
    }
}
