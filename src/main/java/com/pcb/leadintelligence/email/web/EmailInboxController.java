package com.pcb.leadintelligence.email.web;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSyncTaskView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxHandledRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxMailDetailView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxMessageView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxReadResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxResolveRequest;
import com.pcb.leadintelligence.email.service.EmailInboxService;
import com.pcb.leadintelligence.email.service.ImapSyncService;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 收件箱端点（J14，API-12.01～12.04；路径与字段名对齐 Vue {@code emailApi}）。
 *
 * <ul>
 *   <li>{@code GET  /emails} 列表（filter 五档 + keyword + 分页 + stats）；</li>
 *   <li>{@code GET  /emails/{id}} 详情（线程 + 公司/联系人）；</li>
 *   <li>{@code POST /emails/{id}/read} 标记已读；</li>
 *   <li>{@code POST /emails/{id}/mark-handled} 已处理 / 重开；</li>
 *   <li>{@code POST /emails/{id}/resolve-association} 人工关联公司/联系人；</li>
 *   <li>{@code POST /emails/sync} 触发 IMAP 同步（同步执行，返回已完成台账）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/emails")
public class EmailInboxController {

    private final EmailInboxService inboxService;
    private final ImapSyncService imapSyncService;
    private final AuthenticatedOwner authenticatedOwner;

    public EmailInboxController(EmailInboxService inboxService, ImapSyncService imapSyncService,
                                AuthenticatedOwner authenticatedOwner) {
        this.inboxService = inboxService;
        this.imapSyncService = imapSyncService;
        this.authenticatedOwner = authenticatedOwner;
    }

    @GetMapping
    public ApiResponse<InboxPage> list(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "20") int size,
                                       @RequestParam(required = false) String filter,
                                       @RequestParam(required = false) String keyword) {
        return ApiResponse.success(inboxService.list(authenticatedOwner.requireOwnerId(),
                page, size, filter, keyword));
    }

    @GetMapping("/{id}")
    public ApiResponse<InboxMailDetailView> detail(@PathVariable long id) {
        return ApiResponse.success(inboxService.detail(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping("/{id}/read")
    public ApiResponse<InboxReadResult> markRead(@PathVariable long id) {
        return ApiResponse.success(inboxService.markRead(authenticatedOwner.requireOwnerId(), id));
    }

    @PostMapping("/{id}/mark-handled")
    public ApiResponse<InboxMessageView> markHandled(@PathVariable long id,
                                                     @RequestBody(required = false)
                                                             InboxHandledRequest request) {
        return ApiResponse.success(inboxService.markHandled(authenticatedOwner.requireOwnerId(),
                id, request));
    }

    @PostMapping("/{id}/resolve-association")
    public ApiResponse<InboxMessageView> resolveAssociation(@PathVariable long id,
                                                            @RequestBody(required = false)
                                                                    InboxResolveRequest request) {
        return ApiResponse.success(inboxService.resolveAssociation(
                authenticatedOwner.requireOwnerId(), id, request));
    }

    @PostMapping("/sync")
    public ApiResponse<List<EmailSyncTaskView>> sync(@RequestBody(required = false) SyncRequest request) {
        return ApiResponse.success(imapSyncService.sync(authenticatedOwner.requireOwnerId(),
                request == null ? null : request.accountId()));
    }

    /** 同步请求体：{@code {"accountId":123}}；缺省即全部启用账号。 */
    public record SyncRequest(Long accountId) {
    }
}
