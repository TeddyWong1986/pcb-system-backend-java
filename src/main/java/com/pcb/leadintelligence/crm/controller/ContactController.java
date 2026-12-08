package com.pcb.leadintelligence.crm.controller;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.dto.ContactArchiveResultDto;
import com.pcb.leadintelligence.crm.dto.ContactCreatePayload;
import com.pcb.leadintelligence.crm.dto.ContactImportPayload;
import com.pcb.leadintelligence.crm.dto.ContactImportPreviewDto;
import com.pcb.leadintelligence.crm.dto.ContactImportResultDto;
import com.pcb.leadintelligence.crm.dto.ContactListQuery;
import com.pcb.leadintelligence.crm.dto.ContactRowDto;
import com.pcb.leadintelligence.crm.dto.ContactUpdatePayload;
import com.pcb.leadintelligence.crm.dto.ContactWriteResultDto;
import com.pcb.leadintelligence.crm.service.ContactService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import com.pcb.leadintelligence.platform.web.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 联系人模块 HTTP 入口（契约 §4.3 联系人列表/详情/编辑并发/归档恢复/CSV 预检/批量导入）。
 *
 * <p>全部端点要求 Bearer access 令牌（{@code SecurityConfiguration} 默认拒绝未认证请求）。
 * 封套恒为 {@code {code:200,...}}：失败时由 {@code ApiExceptionHandler} 输出
 * {@code {code:401|403|404|409|422,...}}，成功一律 200（创建与批量导入为 HTTP 201）。
 */
@RestController
@RequestMapping("/api/v1/contacts")
@Tag(name = "contacts", description = "联系人列表、详情、编辑、归档/恢复、CSV 预检与批量导入")
public class ContactController {

    private final ContactService contactService;
    private final AuthenticatedOwner authenticatedOwner;

    public ContactController(ContactService contactService, AuthenticatedOwner authenticatedOwner) {
        this.contactService = contactService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "联系人列表（筛选/排序/分页 + stats 冻结口径）")
    public ApiResponse<PageResult<ContactRowDto>> list(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "10") int size,
            @RequestParam(name = "sort", required = false) String sort,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "companyId", required = false) String companyId,
            @RequestParam(name = "jobTitle", required = false) String jobTitle,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "source", required = false) String source,
            @RequestParam(name = "contactability", required = false) String contactability,
            @RequestParam(name = "archived", required = false) String archived) {
        ContactListQuery query = new ContactListQuery();
        query.setPage(page);
        query.setSize(size);
        query.setSort(sort);
        query.setKeyword(keyword);
        query.setCompanyId(companyId);
        query.setJobTitle(jobTitle);
        query.setStatus(status);
        query.setSource(source);
        query.setContactability(contactability);
        query.setArchived(archived);
        return ApiResponse.success(contactService.list(authenticatedOwner, query));
    }

    @PostMapping
    @Operation(summary = "创建联系人（同公司邮箱唯一，201）")
    public ResponseEntity<ApiResponse<ContactWriteResultDto>> create(
            @Valid @RequestBody(required = false) ContactCreatePayload payload) {
        ContactWriteResultDto created = contactService.create(authenticatedOwner, payload);
        return ResponseEntity.status(201).body(ApiResponse.created(created));
    }

    @GetMapping("/{contactId}")
    @Operation(summary = "联系人详情（含联系资格）")
    public ApiResponse<ContactRowDto> detail(@PathVariable("contactId") String contactId) {
        return ApiResponse.success(contactService.detail(authenticatedOwner, contactId));
    }

    @PutMapping("/{contactId}")
    @Operation(summary = "部分字段更新（乐观锁 version，409 STALE_VERSION）")
    public ApiResponse<ContactWriteResultDto> update(
            @PathVariable("contactId") String contactId,
            @RequestBody(required = false) ContactUpdatePayload payload) {
        return ApiResponse.success(contactService.update(authenticatedOwner, contactId, payload));
    }

    @DeleteMapping("/{contactId}")
    @Operation(summary = "归档联系人（重复归档 409 STATE_CONFLICT）")
    public ApiResponse<ContactArchiveResultDto> archive(@PathVariable("contactId") String contactId) {
        return ApiResponse.success(contactService.archive(authenticatedOwner, contactId));
    }

    @PostMapping("/{contactId}/restore")
    @Operation(summary = "恢复已归档联系人")
    public ApiResponse<ContactRowDto> restore(@PathVariable("contactId") String contactId) {
        return ApiResponse.success(contactService.restore(authenticatedOwner, contactId));
    }

    @PostMapping("/import-preview")
    @Operation(summary = "CSV 预检（逐行校验，不写库）")
    public ApiResponse<ContactImportPreviewDto> importPreview(
            @Valid @RequestBody(required = false) ContactImportPayload payload) {
        return ApiResponse.success(contactService.preview(authenticatedOwner, payload));
    }

    @PostMapping("/batch-import")
    @Operation(summary = "批量导入（M1 唯一幂等操作，201）")
    public ResponseEntity<ApiResponse<ContactImportResultDto>> batchImport(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) ContactImportPayload payload) {
        ContactImportResultDto result = contactService.batchImport(authenticatedOwner, idempotencyKey, payload);
        return ResponseEntity.status(201).body(ApiResponse.created(result));
    }
}
