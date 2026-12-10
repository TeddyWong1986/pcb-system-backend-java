package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailPrecheckRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.PrecheckResult;
import com.pcb.leadintelligence.email.service.EmailPrecheckService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 预检 API（J13，API-10.03）：发送前只读检查——账号、模板、变量、公司、联系人、
 * 退订/退信、未处理回复、限额、收件地址。
 *
 * <p>{@code blocking} 中的项阻止发送；{@code warnings} 仅提示。预检结果随作业落库，
 * 是审批快照的一部分（不可变）。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "邮件预览与预检", description = "API-10.02/10.03 预览、预检、人工批准")
public class EmailPrecheckController {

    private final EmailPrecheckService precheckService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailPrecheckController(EmailPrecheckService precheckService, AuthenticatedOwner authenticatedOwner) {
        this.precheckService = precheckService;
        this.authenticatedOwner = authenticatedOwner;
    }

    /**
     * 契约路径 {@code /emails/precheck}（ENDPOINT-INVENTORY.md）与 {@code /email-precheck} 并存，
     * 同上：前端按契约调用 /emails/precheck。
     */
    @PostMapping({"/email-precheck", "/emails/precheck"})
    @Operation(summary = "预检（只读；blocking 项阻止发送）")
    public ApiResponse<PrecheckResult> precheck(@Valid @RequestBody EmailPrecheckRequest request) {
        return ApiResponse.success(precheckService.precheck(authenticatedOwner.requireOwnerId(), request));
    }
}
