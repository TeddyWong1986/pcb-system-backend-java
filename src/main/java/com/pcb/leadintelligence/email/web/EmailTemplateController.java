package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplatesPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateUpdateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateDeleteResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.TemplateSaveResult;
import com.pcb.leadintelligence.email.service.EmailTemplateService;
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

/**
 * 邮件模板 API（J13，API-10.02）：模板 CRUD、版本账本、变量提取。
 *
 * <p>模板与正文的每一次变更都追加版本并推进 version；被 campaign/规则引用的模板删除时
 * 改为禁用（deleted=false, disabled=true）——不可变审批快照因此永远不会指向被删模板。
 */
@RestController
@RequestMapping("/api/v1/email-templates")
@Tag(name = "邮件模板", description = "API-10.02 模板 CRUD 与版本账本")
public class EmailTemplateController {

    private final EmailTemplateService templateService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailTemplateController(EmailTemplateService templateService, AuthenticatedOwner authenticatedOwner) {
        this.templateService = templateService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "模板分页（records + categories 计数 + 全局 variables）")
    public ApiResponse<EmailTemplatesPage> page(@RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size,
                                                @RequestParam(required = false) String category) {
        return ApiResponse.success(
                templateService.page(authenticatedOwner.requireOwnerId(), category, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "模板详情（含版本账本 history）")
    public ApiResponse<com.pcb.leadintelligence.email.dto.EmailDtos.EmailTemplateView> get(@PathVariable long id) {
        return ApiResponse.success(templateService.get(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新建模板（version=1）")
    public ApiResponse<TemplateSaveResult> create(@Valid @RequestBody EmailTemplateCreateRequest request) {
        return ApiResponse.created(templateService.create(authenticatedOwner.requireOwnerId(), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新模板（正文/主题变更推进版本并记录 changed）")
    public ApiResponse<TemplateSaveResult> update(@PathVariable long id,
                                                  @Valid @RequestBody EmailTemplateUpdateRequest request) {
        return ApiResponse.success(templateService.update(authenticatedOwner.requireOwnerId(), id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除模板（被引用时改为禁用）")
    public ApiResponse<TemplateDeleteResult> delete(@PathVariable long id) {
        return ApiResponse.success(templateService.delete(authenticatedOwner.requireOwnerId(), id));
    }
}
