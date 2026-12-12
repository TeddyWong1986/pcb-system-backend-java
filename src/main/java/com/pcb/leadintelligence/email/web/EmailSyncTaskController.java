package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSyncTaskView;
import com.pcb.leadintelligence.email.service.ImapSyncService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 同步台账端点（J14，API-12.02）：{@code GET /email-sync-tasks/{id}}。
 *
 * <p>前端在 POST /emails/sync 后按 id 轮询状态；本实现的同步是同步执行，返回即终态。
 */
@RestController
@RequestMapping("/api/v1/email-sync-tasks")
public class EmailSyncTaskController {

    private final ImapSyncService imapSyncService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailSyncTaskController(ImapSyncService imapSyncService,
                                   AuthenticatedOwner authenticatedOwner) {
        this.imapSyncService = imapSyncService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping("/{id}")
    public ApiResponse<EmailSyncTaskView> task(@PathVariable long id) {
        return ApiResponse.success(imapSyncService.task(authenticatedOwner.requireOwnerId(), id));
    }
}
