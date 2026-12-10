package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignActionResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignCheckResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignDetailView;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignSaveRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignTargetRef;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignView;
import com.pcb.leadintelligence.email.dto.EmailDtos.CampaignsPage;
import com.pcb.leadintelligence.email.service.EmailCampaignService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Campaign 批次 API（J15，EMAIL-FLOW §4：逐收件人审批）。
 *
 * <p>受理链路：
 * <ol>
 *   <li>草稿：POST /email-campaigns（approve=false）→ DRAFT；</li>
 *   <li>受理：approve=true → SCHEDULED/RUNNING，逐收件人预检 + 入队，
 *       拦截的标 BLOCKED（不得整批失败）；</li>
 *   <li>check：POST /email-campaigns/check 无副作用预检（Chrome 呈现每人 block/warn）。</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Campaign 批次", description = "API-10.04 逐收件人审批、批次受理")
public class EmailCampaignController {

    private final EmailCampaignService campaignService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailCampaignController(EmailCampaignService campaignService,
                                   AuthenticatedOwner authenticatedOwner) {
        this.campaignService = campaignService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @PostMapping("/email-campaigns")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "保存草稿或受理批次（approve=true 时逐人审批并入队）")
    public ApiResponse<CampaignView> save(@Valid @RequestBody CampaignSaveRequest request) {
        long ownerId = authenticatedOwner.requireOwnerId();
        long draftId = request.id() == null ? 0 : request.id();
        if (request.approve()) {
            // 受理：新建或更新草稿后立即逐人审批并入队。
            if (draftId > 0) {
                campaignService.createOrUpdateDraft(ownerId, request.name(),
                        request.templateId(), request.accountId(), request.targets(),
                        request.scheduleAt(), draftId);
                return ApiResponse.created(campaignService.submit(ownerId, draftId,
                        true, authenticatedOwner.requireUserId()));
            }
            return ApiResponse.created(campaignService.createAndSubmit(ownerId, request.name(),
                    request.templateId(), request.accountId(), request.targets(),
                    request.scheduleAt(), authenticatedOwner.requireUserId()));
        }
        return ApiResponse.created(campaignService.createOrUpdateDraft(
                ownerId, request.name(), request.templateId(), request.accountId(),
                request.targets(), request.scheduleAt(), draftId));
    }

    @GetMapping("/email-campaigns")
    @Operation(summary = "Campaign 分页（状态统计卡）")
    public ApiResponse<CampaignsPage> list(@RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(
                campaignService.page(authenticatedOwner.requireOwnerId(), page, size));
    }

    @GetMapping("/email-campaigns/{id}")
    @Operation(summary = "Campaign 详情（逐收件人状态）")
    public ApiResponse<CampaignDetailView> get(@PathVariable long id) {
        return ApiResponse.success(
                campaignService.detail(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping("/email-campaigns/check")
    @Operation(summary = "逐收件人预检（无副作用）")
    public ApiResponse<CampaignCheckResult> check(@Valid @RequestBody CampaignCheckRequest request) {
        return ApiResponse.success(campaignService.check(
                authenticatedOwner.requireOwnerId(), request.templateId(), request.accountId(),
                request.targets()));
    }

    @PostMapping("/email-campaigns/{id}/pause")
    @Operation(summary = "暂停 Campaign（QUEUED 作业与 target 同步置 PAUSED）")
    public ApiResponse<CampaignActionResult> pause(@PathVariable long id) {
        return ApiResponse.success(campaignService.pause(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping("/email-campaigns/{id}/resume")
    @Operation(summary = "恢复 Campaign（逐人重校验后 PAUSED 作业回 QUEUED）")
    public ApiResponse<CampaignActionResult> resume(@PathVariable long id) {
        return ApiResponse.success(campaignService.resume(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping("/email-campaigns/{id}/cancel")
    @Operation(summary = "取消 Campaign（未发送 target → CANCELLED）")
    public ApiResponse<CampaignActionResult> cancel(@PathVariable long id) {
        return ApiResponse.success(campaignService.cancel(authenticatedOwner.requireOwnerId(), id));
    }

    /** check 请求体（templateId/accountId + targets）。 */
    public record CampaignCheckRequest(Long templateId, Long accountId,
                                       List<CampaignTargetRef> targets) {
    }
}
