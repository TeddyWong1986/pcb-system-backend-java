package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountDeleteResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountEnabledRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountEnabledResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountSaveResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountTestRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountTestResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountUpdateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountView;
import com.pcb.leadintelligence.email.service.EmailAccountService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 邮箱账号 API（J13，API-10.01）：SMTP/IMAP 配置、试连、启用/禁用、删除。
 *
 * <p>凭据边界：口令只进 credential_vault（写-only），任何响应只回 credentialHint（末 4 位）。
 * 试连可分别诊断 SMTP/IMAP（Q-17）：未配置的协议跳过，已配置的按真实协议试连。
 */
@RestController
@RequestMapping("/api/v1/email-accounts")
@Tag(name = "邮箱账号", description = "API-10.01 SMTP/IMAP 配置与试连")
public class EmailAccountController {

    private final EmailAccountService accountService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailAccountController(EmailAccountService accountService, AuthenticatedOwner authenticatedOwner) {
        this.accountService = accountService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "邮箱账号分页列表（含 SMTP/IMAP 连接状态、脱敏提示）")
    public ApiResponse<List<EmailAccountView>> list(@RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(accountService.list(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "邮箱账号详情")
    public ApiResponse<EmailAccountView> get(@PathVariable long id) {
        return ApiResponse.success(accountService.get(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新增邮箱账号（口令只写凭据库，响应只回脱敏提示）")
    public ApiResponse<AccountSaveResult> create(@Valid @RequestBody EmailAccountCreateRequest request) {
        return ApiResponse.created(accountService.create(authenticatedOwner.requireOwnerId(), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新邮箱账号（改 SMTP/IMAP 配置后 retestRequired=true，须重测）")
    public ApiResponse<AccountSaveResult> update(@PathVariable long id,
                                                 @Valid @RequestBody EmailAccountUpdateRequest request) {
        return ApiResponse.success(accountService.update(authenticatedOwner.requireOwnerId(), id, request));
    }

    @PostMapping("/{id}/test")
    @Operation(summary = "SMTP/IMAP 试连（protocol=smtp|imap|both，可分别诊断）")
    public ApiResponse<java.util.List<AccountTestResult>> test(@PathVariable long id,
                                                              @RequestBody(required = false) AccountTestRequest request) {
        String protocol = request == null ? "both" : request.protocol();
        return ApiResponse.success(accountService.test(authenticatedOwner.requireOwnerId(), id, protocol));
    }

    @PutMapping("/{id}/enabled")
    @Operation(summary = "启用/禁用（禁用会暂停该账号的 QUEUED 作业）")
    public ApiResponse<AccountEnabledResult> setEnabled(@PathVariable long id,
                                                       @Valid @RequestBody AccountEnabledRequest request) {
        return ApiResponse.success(accountService.setEnabled(authenticatedOwner.requireOwnerId(), id, request.enabled()));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除账号（仍有 QUEUED 作业时拒绝）")
    public ApiResponse<AccountDeleteResult> delete(@PathVariable long id) {
        return ApiResponse.success(accountService.delete(authenticatedOwner.requireOwnerId(), id));
    }
}
