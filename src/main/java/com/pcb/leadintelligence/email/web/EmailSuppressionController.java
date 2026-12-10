package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionItem;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionRemoveRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.SuppressionsPage;
import com.pcb.leadintelligence.email.service.EmailSuppressionService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 抑制名单端点（J15，API-10.04 / VUE-CONTRACT-DIFF.md 契约路径）。
 *
 * <p>GET /suppressions 列表；POST /suppressions 添加；DELETE /suppressions/{id} 移除。
 */
@RestController
@RequestMapping("/api/v1/suppressions")
public class EmailSuppressionController {

    private final EmailSuppressionService suppressionService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailSuppressionController(EmailSuppressionService suppressionService,
                                      AuthenticatedOwner authenticatedOwner) {
        this.suppressionService = suppressionService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    public ApiResponse<SuppressionsPage> list(@RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String reason) {
        return ApiResponse.success(suppressionService.list(
                authenticatedOwner.requireOwnerId(), page, size, keyword, reason));
    }

    @PostMapping
    public ApiResponse<SuppressionItem> create(@Valid @RequestBody SuppressionCreateRequest request) {
        SuppressionItem item = suppressionService.create(
                authenticatedOwner.requireOwnerId(), request);
        return ApiResponse.success(item);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> remove(@PathVariable long id,
                                                   @RequestBody(required = false)
                                                           SuppressionRemoveRequest request) {
        return ApiResponse.success(suppressionService.remove(
                authenticatedOwner.requireOwnerId(), id, request));
    }
}
