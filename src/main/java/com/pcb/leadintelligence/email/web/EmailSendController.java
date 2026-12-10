package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSendRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSendResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobStats;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobsPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.SendJobView;
import com.pcb.leadintelligence.email.service.EmailSendService;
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

/**
 * 邮件发送 API（J13，API-10.03）：人工批准 + 幂等 + 不可变审批快照。
 *
 * <p>受理链路（Q-18）：
 * <ol>
 *   <li>approved 必须显式 true，否则 VALIDATION_FAILED（Chrome 呈现字段错误）；</li>
 *   <li>previewId 存在时重核指纹：过期或内容/账号/模板版本已变 → STATE_CONFLICT（须重新预览并批准）；</li>
 *   <li>idempotencyKey 命中 → 原样重放（replayed=true，不重复受理）；</li>
 *   <li>预检 blocking 非空 → VALIDATION_FAILED；</li>
 *   <li>审批快照 + SendJob（QUEUED）同事务落库，Outbox 事件同事务发布。</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "邮件发送", description = "API-10.03 人工批准、幂等、不可变审批快照")
public class EmailSendController {

    private final EmailSendService sendService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailSendController(EmailSendService sendService, AuthenticatedOwner authenticatedOwner) {
        this.sendService = sendService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @PostMapping("/emails/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "发送（202：人工批准 + 幂等；同幂等键重放）")
    public ApiResponse<EmailSendResult> send(@Valid @RequestBody EmailSendRequest request) {
        return ApiResponse.accepted(
                sendService.send(authenticatedOwner.requireOwnerId(), authenticatedOwner, request));
    }

    @GetMapping("/email-send-jobs")
    @Operation(summary = "发送作业分页（keyword 搜索收件人/主题 + stats 统计）")
    public ApiResponse<SendJobsPage> list(@RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) String keyword) {
        return ApiResponse.success(
                sendService.page(authenticatedOwner.requireOwnerId(), keyword, page, size));
    }

    @GetMapping("/email-send-jobs/{id}")
    @Operation(summary = "发送作业详情（预检快照 + 审计事件）")
    public ApiResponse<SendJobView> get(@PathVariable long id) {
        return ApiResponse.success(sendService.get(authenticatedOwner.requireOwnerId(), id));
    }

    // ---------------------------------------------------------------------
    // J15：取消 / 暂停 / 恢复 / 人工核对
    // ---------------------------------------------------------------------

    @PostMapping("/email-send-jobs/{id}/cancel")
    @Operation(summary = "取消未开始作业（QUEUED/PAUSED → CANCELLED）")
    public ApiResponse<Void> cancel(@PathVariable long id) {
        sendService.cancel(authenticatedOwner.requireOwnerId(), id);
        return ApiResponse.success(null);
    }

    @PostMapping("/email-send-jobs/{id}/pause")
    @Operation(summary = "暂停未开始作业（QUEUED → PAUSED）")
    public ApiResponse<Void> pause(@PathVariable long id) {
        sendService.pause(authenticatedOwner.requireOwnerId(), id);
        return ApiResponse.success(null);
    }

    @PostMapping("/email-send-jobs/{id}/resume")
    @Operation(summary = "恢复暂停作业（PAUSED → QUEUED）")
    public ApiResponse<Void> resume(@PathVariable long id) {
        sendService.resume(authenticatedOwner.requireOwnerId(), id);
        return ApiResponse.success(null);
    }

    @PostMapping("/email-send-jobs/{id}/reconcile")
    @Operation(summary = "人工核对 UNKNOWN 作业（SENT / NOT_SENT）")
    public ApiResponse<SendJobView> reconcile(@PathVariable long id,
                                              @RequestParam String outcome) {
        return ApiResponse.success(
                sendService.reconcile(authenticatedOwner.requireOwnerId(), id, outcome));
    }
}
