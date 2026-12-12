package com.pcb.leadintelligence.crm.controller;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.dto.CompanyArchivePayload;
import com.pcb.leadintelligence.crm.dto.CompanyCreatePayload;
import com.pcb.leadintelligence.crm.dto.CompanyDetailDto;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportBatch;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportPayload;
import com.pcb.leadintelligence.crm.dto.CompanyImportDtos.CompanyImportPreview;
import com.pcb.leadintelligence.crm.dto.CompanyListQuery;
import com.pcb.leadintelligence.crm.dto.CompanyRowDto;
import com.pcb.leadintelligence.crm.dto.CompanySourcesDto;
import com.pcb.leadintelligence.crm.dto.CompanyTimelineDto;
import com.pcb.leadintelligence.crm.dto.CompanyUpdatePayload;
import com.pcb.leadintelligence.crm.dto.CompanyUpdateResultDto;
import com.pcb.leadintelligence.crm.dto.CompanyArchiveResultDto;
import com.pcb.leadintelligence.crm.dto.ContactRowDto;
import com.pcb.leadintelligence.crm.service.CompanyImportService;
import com.pcb.leadintelligence.crm.service.CompanyService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公司模块 HTTP 入口（契约 §4.2 公司列表/详情/编辑并发/归档恢复/来源/时间线）。
 *
 * <p>全部端点要求 Bearer access 令牌（{@code SecurityConfiguration} 默认拒绝未认证请求）。
 * 封套恒为 {@code {code:200,...}}：失败时由 {@code ApiExceptionHandler} 输出
 * {@code {code:401|403|404|409|422,...}}，成功一律 200（POST 创建为 HTTP 201）。
 */
@RestController
@RequestMapping("/api/v1/companies")
@Tag(name = "companies", description = "公司列表、详情、编辑、归档/恢复、来源与时间线")
public class CompanyController {

    private final CompanyService companyService;
    private final CompanyImportService companyImportService;
    private final ContactService contactService;
    private final AuthenticatedOwner authenticatedOwner;

    public CompanyController(CompanyService companyService, CompanyImportService companyImportService,
                             ContactService contactService, AuthenticatedOwner authenticatedOwner) {
        this.companyService = companyService;
        this.companyImportService = companyImportService;
        this.contactService = contactService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    @Operation(summary = "公司列表（筛选/排序/分页 + stats 冻结口径）")
    public ApiResponse<PageResult<CompanyRowDto>> list(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "10") int size,
            @RequestParam(name = "sort", required = false) String sort,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "industry", required = false) String industry,
            @RequestParam(name = "companyType", required = false) String companyType,
            @RequestParam(name = "grade", required = false) String grade,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "source", required = false) String source,
            @RequestParam(name = "archived", required = false) Boolean archived) {
        CompanyListQuery query = new CompanyListQuery();
        query.setPage(page);
        query.setSize(size);
        query.setSort(sort);
        query.setKeyword(keyword);
        query.setCountry(country);
        query.setIndustry(industry);
        query.setCompanyType(companyType);
        query.setGrade(grade);
        query.setStatus(status);
        query.setSource(source);
        query.setArchived(archived);
        return ApiResponse.success(companyService.list(authenticatedOwner, query));
    }

    @PostMapping
    @Operation(summary = "创建公司（域名唯一，201）")
    public ResponseEntity<ApiResponse<CompanyRowDto>> create(
            @Valid @RequestBody(required = false) CompanyCreatePayload payload) {
        CompanyRowDto created = companyService.create(authenticatedOwner, payload);
        return ResponseEntity.status(201).body(ApiResponse.created(created));
    }

    @GetMapping("/{companyId}")
    @Operation(summary = "公司详情（含阶段映射）")
    public ApiResponse<CompanyDetailDto> detail(@PathVariable("companyId") String companyId) {
        return ApiResponse.success(companyService.detail(authenticatedOwner, companyId));
    }

    @PostMapping("/import-preview")
    @Operation(summary = "公司 CSV 预检（逐行判定 create/link/review/invalid，不写库）")
    public ApiResponse<CompanyImportPreview> importPreview(
            @RequestBody(required = false) CompanyImportPayload payload) {
        return ApiResponse.success(
                companyImportService.preview(authenticatedOwner.requireOwnerId(), payload));
    }

    @PostMapping("/batch-import")
    @Operation(summary = "公司 CSV 批量导入（幂等，201；结果落 import_batches 账本）")
    public ResponseEntity<ApiResponse<CompanyImportBatch>> batchImport(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) CompanyImportPayload payload) {
        CompanyImportBatch result = companyImportService.batchImport(authenticatedOwner, idempotencyKey, payload);
        return ResponseEntity.status(201).body(ApiResponse.created(result));
    }

    @PutMapping("/{companyId}")
    @Operation(summary = "部分字段更新（乐观锁 version，409 STALE_VERSION）")
    public ApiResponse<CompanyUpdateResultDto> update(
            @PathVariable("companyId") String companyId,
            @RequestBody(required = false) CompanyUpdatePayload payload) {
        return ApiResponse.success(companyService.update(authenticatedOwner, companyId, payload));
    }

    @DeleteMapping("/{companyId}")
    @Operation(summary = "归档公司（可选 body.reason）")
    public ApiResponse<CompanyArchiveResultDto> archive(
            @PathVariable("companyId") String companyId,
            @RequestBody(required = false) CompanyArchivePayload payload) {
        return ApiResponse.success(companyService.archive(authenticatedOwner, companyId, payload));
    }

    @PostMapping("/{companyId}/restore")
    @Operation(summary = "恢复已归档公司")
    public ApiResponse<CompanyDetailDto> restore(@PathVariable("companyId") String companyId) {
        return ApiResponse.success(companyService.restore(authenticatedOwner, companyId));
    }

    @GetMapping("/{companyId}/sources")
    @Operation(summary = "公司来源记录")
    public ApiResponse<CompanySourcesDto> sources(@PathVariable("companyId") String companyId) {
        return ApiResponse.success(companyService.sources(authenticatedOwner, companyId));
    }

    @GetMapping("/{companyId}/timeline")
    @Operation(summary = "公司时间线（审计 + 来源事件）")
    public ApiResponse<CompanyTimelineDto> timeline(@PathVariable("companyId") String companyId) {
        return ApiResponse.success(companyService.timeline(authenticatedOwner, companyId));
    }

    /**
     * 单公司联系人列表（契约 §4.3，无 stats）。
     *
     * <p>挂在公司资源下而不是 {@code /contacts?companyId=}，是因为语义要求父公司先存在：
     * 公司不存在时必须是 404 而不是空列表。
     */
    @GetMapping("/{companyId}/contacts")
    @Operation(summary = "公司联系人列表（无 stats，父公司不存在 404）")
    public ApiResponse<PageResult<ContactRowDto>> contacts(
            @PathVariable("companyId") String companyId,
            @RequestParam(name = "page", defaultValue = "1") Integer page,
            @RequestParam(name = "size", defaultValue = "10") Integer size,
            @RequestParam(name = "archived", required = false) String archived) {
        return ApiResponse.success(contactService.listByCompany(authenticatedOwner, companyId, page, size, archived));
    }
}
