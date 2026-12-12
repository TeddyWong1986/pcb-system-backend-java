package com.pcb.leadintelligence.email.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 邮件账号、模板、预览、预检、审批与发送的 DTO 契约（API-CONTRACT §10.2/10.3）。
 * 视图类永不包含口令；凭据只经 credential_vault 引用。
 */
public final class EmailDtos {

    private EmailDtos() {
    }

    // ---------------------------------------------------------------------
    // 邮箱账号（API-10.02）
    // ---------------------------------------------------------------------

    /** 账号视图（GET /email-accounts、保存结果）。永不包含口令。id 为字符串（雪花 ID 超出 JS 安全整数）。 */
    public record EmailAccountView(String id, String accountName, String emailAddress,
                                   String senderName, String authType,
                                   String smtpHost, int smtpPort, String smtpSecurity,
                                   String imapHost, Integer imapPort, String imapSecurity,
                                   String username, int dailyLimit, int sentToday, int queued,
                                   String smtpStatus, String imapStatus,
                                   String smtpMessage, String imapMessage,
                                   boolean enabled, OffsetDateTime lastTestAt,
                                   OffsetDateTime lastSyncAt, OffsetDateTime createdAt,
                                   String credentialHint, Map<String, Object> checkpoint) {
    }

    /** 新建账号（POST /email-accounts）。口令非空才覆盖凭据库。 */
    public record EmailAccountCreateRequest(@NotBlank String accountName,
                                           @NotBlank String emailAddress,
                                           String senderName,
                                           @NotBlank String smtpHost,
                                           @NotNull @Min(1) @Max(65535) Integer smtpPort,
                                           @NotBlank String smtpSecurity,
                                           String smtpUsername,
                                           String smtpPassword,
                                           String imapHost,
                                           Integer imapPort,
                                           String imapSecurity,
                                           String imapUsername,
                                           String imapPassword,
                                           @NotNull @Min(1) @Max(2000) Integer dailyLimit,
                                           Boolean enabled,
                                           String authType) {
    }

    /** 更新账号（PUT /email-accounts/{id}）。null 字段保持原值。 */
    public record EmailAccountUpdateRequest(String accountName,
                                            String emailAddress,
                                            String senderName,
                                            String smtpHost,
                                            Integer smtpPort,
                                            String smtpSecurity,
                                            String smtpUsername,
                                            String smtpPassword,
                                            String imapHost,
                                            Integer imapPort,
                                            String imapSecurity,
                                            String imapUsername,
                                            String imapPassword,
                                            Integer dailyLimit,
                                            Boolean enabled,
                                            String authType) {
    }

    /** 保存结果：账号视图 + 是否需要重测（改过 SMTP/IMAP 配置时 true）。 */
    public record AccountSaveResult(EmailAccountView account, boolean retestRequired) {
    }

    /** 试连请求（POST /email-accounts/{id}/test）。 */
    public record AccountTestRequest(String protocol) {
    }

    /** 试连结果：逐协议可诊断（Q-17）。 */
    public record AccountTestResult(String protocol, String status, String message,
                                    EmailAccountView account) {
    }

    /** 启用/禁用请求（PUT /email-accounts/{id}/enabled）。 */
    public record AccountEnabledRequest(boolean enabled) {
    }

    /** 启用/禁用结果：附被暂停的 QUEUED 作业数。 */
    public record AccountEnabledResult(EmailAccountView account, boolean enabled,
                                       int pausedJobs) {
    }

    /** 删除结果（DELETE /email-accounts/{id}）。 */
    public record AccountDeleteResult(boolean deleted, boolean disabled) {
    }

    // ---------------------------------------------------------------------
    // 模板与版本（API-10.02）
    // ---------------------------------------------------------------------

    /** 模板视图：variables 从正文提取；history 为版本账本。id 为字符串（雪花 ID 精度）。 */
    public record EmailTemplateView(String id, String templateName, String category, String language,
                                    String subject, String body, List<String> variables,
                                    boolean enabled, int usageCount, int version,
                                    OffsetDateTime createdAt, OffsetDateTime updatedAt,
                                    List<TemplateHistoryEntry> history,
                                    List<Long> usedByCampaigns, List<Long> usedByRules) {
    }

    /** 版本账本条目（模板历史：不可变快照，含该版本 subject/body 原文）。 */
    public record TemplateHistoryEntry(OffsetDateTime at, String event, String detail,
                                       List<String> changedFields,
                                       int version, String subject, String body) {
    }

    /** 新建模板（POST /email-templates）。 */
    public record EmailTemplateCreateRequest(@NotBlank String templateName,
                                              String category,
                                              String language,
                                              @NotBlank String subject,
                                              @NotBlank String body,
                                              Boolean enabled) {
    }

    /** 更新模板（PUT /email-templates/{id}）。正文/主题变更追加版本并推进 version。 */
    public record EmailTemplateUpdateRequest(String templateName,
                                              String category,
                                              String language,
                                              String subject,
                                              String body,
                                              Boolean enabled) {
    }

    /** 保存结果：版本号与本次变更字段（changed）。id 为字符串。 */
    public record TemplateSaveResult(String id, int version, List<String> changed,
                                     boolean contentChanged) {
    }

    /** 删除结果：被引用模板改为禁用（deleted=false, disabled=true）。 */
    public record TemplateDeleteResult(boolean deleted, boolean disabled) {
    }

    /** 模板分页（GET /email-templates）：records + categories 计数 + 全局 variables。 */
    public record EmailTemplatesPage(List<EmailTemplateView> records, long total,
                                     int page, int size,
                                     List<TemplateCategoryCount> categories,
                                     List<String> variables) {
    }

    /** 分类计数（categories）。 */
    public record TemplateCategoryCount(String key, long count) {
    }

    // ---------------------------------------------------------------------
    // 预览与指纹（API-10.02/10.03）
    // ---------------------------------------------------------------------

    /** 预览请求：渲染变量 + 冻结指纹。 */
    public record EmailPreviewRequest(Long templateId, String subject, String body,
                                      Long companyId, String contactId, Long accountId,
                                      String productName, String to) {
    }

    /** 预览结果：missing 为未替换变量，unknown 为无法解析的引用。previewId 为字符串。 */
    public record EmailPreviewResult(String previewId, String fingerprint, String subject,
                                     String body, List<String> missing, List<String> unknown,
                                     Map<String, Object> context, String to,
                                     OffsetDateTime expiresAt) {
    }

    // ---------------------------------------------------------------------
    // 预检（API-10.03）
    // ---------------------------------------------------------------------

    /** 预检请求：只读检查（账号、模板、变量、公司、联系人、退订/退信、未处理回复、限额）。 */
    public record EmailPrecheckRequest(Long accountId, Long templateId, String subject,
                                       String body, Long companyId, String contactId,
                                       String to) {
    }

    /** 单项检查：state=ok/warn/block。 */
    public record PrecheckCheck(String key, String label, String state, String message) {
    }

    /** 预检结果：blocking 中的项阻断发送，warnings 仅提示。 */
    public record PrecheckResult(List<PrecheckCheck> checks, List<PrecheckCheck> blocking,
                                 List<PrecheckCheck> warnings) {
    }

    // ---------------------------------------------------------------------
    // 审批与发送（API-10.03）
    // ---------------------------------------------------------------------

    /** 发送请求：approved 必须显式为 true（人工批准），idempotencyKey 稳定。 */
    public record EmailSendRequest(Long accountId, Long companyId, String contactId, String to,
                                  String subject, String body, Long templateId,
                                  boolean approved, Boolean aiGenerated, String approvalNote,
                                  OffsetDateTime scheduleAt, Long replyToEmailId,
                                  Long followupTaskId, String idempotencyKey,
                                  Long previewId) {
    }

    /** 发送作业视图（列表/详情；checks 为预检快照，events 为审计事件）。id/campaignId 为字符串。 */
    public record SendJobView(String id, String campaignId, long accountId, long companyId,
                              String contactId, String to, String subject, String body,
                              Long templateId, Integer templateVersion, boolean aiGenerated,
                              OffsetDateTime approvedAt, String approvedBy, String approvalNote,
                              OffsetDateTime scheduleAt, OffsetDateTime createdAt,
                              String status, String messageId, Long replyToEmailId,
                              String replyToMessageId, Long followupTaskId,
                              PrecheckResult checks, String idempotencyKey,
                              List<SendJobEvent> events,
                              List<PrecheckCheck> workerChecks, String error,
                              Map<String, Object> reconcile,
                              String companyName, String contactName, String accountEmail,
                              String campaignName, boolean replied, Long replyId,
                              boolean bounced, OffsetDateTime sentAt,
                              String blockedReason) {
    }

    /** 作业审计事件。 */
    public record SendJobEvent(OffsetDateTime at, String event, String detail) {
    }

    /** 作业统计（send-jobs 列表页 stats）。 */
    public record SendJobStats(long total, long queued, long accepted, long failed,
                               long unknown, long blocked, long paused, long cancelled,
                               long replied, long bounced) {
    }

    /** 作业分页（GET /email-send-jobs）。 */
    public record SendJobsPage(List<SendJobView> records, long total, int page, int size,
                               SendJobStats stats) {
    }

    /** 发送结果（POST /emails/send，202）：replayed=true 表示同幂等键重放。 */
    public record EmailSendResult(SendJobView job, boolean replayed) {
    }

    // ---------------------------------------------------------------------
    // J15：Campaign 批次（逐收件人审批）
    // ---------------------------------------------------------------------

    /** Campaign 保存请求（草稿创建/更新；approve=true 时受理并逐人审批）。 */
    public record CampaignSaveRequest(Long id, @NotBlank String name, Long templateId,
                                      Long accountId, List<CampaignTargetRef> targets,
                                      OffsetDateTime scheduleAt, boolean approve) {
    }

    /** Campaign 收件人引用（companyId + 可选 contactId，contactId 为字符串兼容 CRM）。 */
    public record CampaignTargetRef(long companyId, String contactId) {
    }

    /** Campaign 视图（列表/创建/更新响应；逐状态计数回填前端统计列）。id 为字符串。 */
    public record CampaignView(String id, String name, int targetLeads, Long templateId,
                               String templateName, Long accountId, String accountName,
                               String accountEmail, int sentCount, int replyCount,
                               double replyRate, String status, OffsetDateTime scheduledAt,
                               OffsetDateTime createdAt, Integer accepted, Integer failed,
                               Integer unknown, Integer blocked, Integer queued,
                               Integer paused, Integer cancelled, Integer replies,
                               OffsetDateTime startedAt, OffsetDateTime pausedAt,
                               OffsetDateTime completedAt, OffsetDateTime approvedAt,
                               Long approvedBy) {
    }

    /** Campaign 收件人视图（详情抽屉逐人状态；字段名对齐前端 CampaignTarget）。jobId 为字符串。 */
    public record CampaignTargetView(long companyId, String companyName, String contactId,
                                     String contactName, String email, String status,
                                     String jobId, String reason) {
    }

    /**
     * Campaign 动作结果（pause/resume/cancel 响应，对齐前端 CampaignActionResult = Campaign
     * 全字段 + 本次动作计数）：前端拿到后直接用于 toast 与行内刷新，字段必须平铺。
     *
     * <p>{@code blocked} 与原型一致地承担双重语义：恢复动作里它是「本次重校验被拦截的收件人数」
     * （前端 {@code resumedBlocked} toast 直接读它），其余动作回填 Campaign 的 BLOCKED 计数。
     */
    public record CampaignActionResult(String id, String name, int targetLeads, Long templateId,
                                       String templateName, Long accountId, String accountName,
                                       String accountEmail, int sentCount, int replyCount,
                                       double replyRate, String status, OffsetDateTime scheduledAt,
                                       OffsetDateTime createdAt, Integer accepted, Integer failed,
                                       Integer unknown, Integer blocked, Integer queued,
                                       Integer paused, Integer cancelled, Integer replies,
                                       OffsetDateTime startedAt, OffsetDateTime pausedAt,
                                       OffsetDateTime completedAt, OffsetDateTime approvedAt,
                                       Long approvedBy, int pausedJobs, int requeued,
                                       int cancelledJobs) {

        /** pause/cancel 用：blocked 回填 Campaign 的 BLOCKED 计数。 */
        public static CampaignActionResult of(CampaignView v, int pausedJobs, int requeued,
                                              int cancelledJobs) {
            return build(v, v.blocked(), pausedJobs, requeued, cancelledJobs);
        }

        /** resume 用：blocked 为本次重校验拦截数（前端 toast 依赖）。 */
        public static CampaignActionResult ofResume(CampaignView v, int requeued, int blocked) {
            return build(v, blocked, 0, requeued, 0);
        }

        private static CampaignActionResult build(CampaignView v, Integer blocked, int pausedJobs,
                                                  int requeued, int cancelledJobs) {
            return new CampaignActionResult(v.id(), v.name(), v.targetLeads(), v.templateId(),
                    v.templateName(), v.accountId(), v.accountName(), v.accountEmail(),
                    v.sentCount(), v.replyCount(), v.replyRate(), v.status(), v.scheduledAt(),
                    v.createdAt(), v.accepted(), v.failed(), v.unknown(), blocked, v.queued(),
                    v.paused(), v.cancelled(), v.replies(), v.startedAt(), v.pausedAt(),
                    v.completedAt(), v.approvedAt(), v.approvedBy(),
                    pausedJobs, requeued, cancelledJobs);
        }
    }

    /** Campaign 详情（GET /email-campaigns/{id}）。 */
    public record CampaignDetailView(CampaignView campaign,
                                    List<CampaignTargetView> targets) {
    }

    /** Campaign 预检行（POST /email-campaigns/check）。 */
    public record CampaignCheckRow(long companyId, String contactId, String companyName,
                                   String email, boolean ok, List<String> blocks,
                                   List<String> warnings, String subject, String body) {
    }

    /** 预检账号限额摘要（前端 check 结果卡）。 */
    public record CampaignAccountLimit(String email, int limit, int sentToday,
                                       int daysNeeded) {
    }

    /** Campaign 预检结果（逐人 rows + 汇总）。 */
    public record CampaignCheckResult(List<CampaignCheckRow> rows, int sendable, int blocked,
                                     int warnings, CampaignAccountLimit account) {
    }

    /** Campaign 状态计数（列表页 stats 卡）。 */
    public record CampaignStats(long total, long draft, long scheduled, long running,
                                long completed, long paused, long cancelled) {
    }

    /** Campaign 分页（GET /email-campaigns）。 */
    public record CampaignsPage(List<CampaignView> records, long total, int page, int size,
                                CampaignStats stats) {
    }

    // ---------- J15：抑制名单（/suppressions） ----------

    /** 抑制创建请求（POST /suppressions）。 */
    public record SuppressionCreateRequest(String type, String value, String reason,
                                            String note, Long emailId) {
    }

    /** 抑制移除请求（DELETE /suppressions/{id}）。 */
    public record SuppressionRemoveRequest(String evidence, Boolean consentConfirmed) {
    }

    /** 抑制行当前命中的联系人。 */
    public record SuppressedContactView(String id, String fullName, long companyId) {
    }

    /** 抑制条目（GET /suppressions 行）。 */
    public record SuppressionItem(String id, String type, String value, String reason,
                                  String note, String source, String addedAt,
                                  String removedAt, String removedBy,
                                  List<SuppressedContactView> contacts) {
    }

    /** 抑制统计（stats 卡）。 */
    public record SuppressionStats(long total, long unsubscribed, long bounced,
                                   long invalid, long manual, long removed) {
    }

    /** 抑制分页（GET /suppressions）。 */
    public record SuppressionsPage(List<SuppressionItem> records, long total, int page, int size,
                                   SuppressionStats stats) {
    }

    // ---------------------------------------------------------------------
    // J14：收件箱（API-12.01～12.04）
    // ---------------------------------------------------------------------

    /** 收件箱五档计数（stats 卡；口径与列表 filter 一致）。 */
    public record InboxStats(long all, long unread, long unhandled, long unmatched, long system) {
    }

    /**
     * 收件箱行视图（列表与更新接口共用）。
     *
     * <p>字段名与 Vue {@code InboxMessage} 一一对应：{@code receivedAt} 是 ISO 字符串，
     * {@code at} 是同一时刻的毫秒值（前端排序/时间轴直接用后者）；{@code id}/{@code contactId}
     * 为字符串（雪花 ID 超出 JS 安全整数）。
     */
    public record InboxMessageView(String id, Long accountId, String accountName, String fromName,
                                   String fromEmail, String to, Long companyId, String companyName,
                                   String contactId, String contactName, String subject,
                                   String preview, String body, String receivedAt, long at,
                                   boolean isRead, boolean handled, String handledAt,
                                   String handledNote, String kind, String association,
                                   String matchedBy, String inReplyTo, String messageId,
                                   boolean hasAnalysis, String rfqId, boolean suppressed,
                                   String suppressedReason) {
    }

    /** 收件箱分页（GET /emails）。 */
    public record InboxPage(List<InboxMessageView> records, long total, int page, int size,
                            InboxStats stats) {
    }

    /** 线程条目（入站消息与出站发信混排，按时间倒序）。 */
    public record InboxThreadItem(long id, String direction, String kind, String subject, long at,
                                  String from, String to, String smtpStatus, boolean bounced,
                                  String body) {
    }

    /** 详情里的公司摘要（只带收件箱侧栏需要的字段）。 */
    public record InboxCompanyView(long id, String companyName, String countryCode,
                                   String leadStatus, String leadGrade, String website,
                                   boolean archived) {
    }

    /** 详情里的联系人摘要。 */
    public record InboxContactView(String id, String fullName, String jobTitle, String email,
                                   String emailStatus) {
    }

    /**
     * 收件箱详情（GET /emails/{id}）：行字段平铺 + 线程 + 公司/联系人 + 分析（J21 前恒 null）。
     *
     * <p>显式输出 null 字段：详情是前端侧栏的完整快照，缺字段与「没有值」必须可区分。
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record InboxMailDetailView(String id, Long accountId, String accountName,
                                      String fromName, String fromEmail, String to,
                                      Long companyId, String companyName, String contactId,
                                      String contactName, String subject, String preview,
                                      String body, String receivedAt, long at, boolean isRead,
                                      boolean handled, String handledAt, String handledNote,
                                      String kind, String association, String matchedBy,
                                      String inReplyTo, String messageId, boolean hasAnalysis,
                                      String rfqId, boolean suppressed, String suppressedReason,
                                      List<InboxThreadItem> thread, InboxCompanyView company,
                                      InboxContactView contact, Object analysis) {

        /** 从行视图平铺构造详情（analysis 由 J21 接入，当前恒 null）。 */
        public static InboxMailDetailView of(InboxMessageView view, List<InboxThreadItem> thread,
                                             InboxCompanyView company, InboxContactView contact) {
            return new InboxMailDetailView(view.id(), view.accountId(), view.accountName(),
                    view.fromName(), view.fromEmail(), view.to(), view.companyId(),
                    view.companyName(), view.contactId(), view.contactName(), view.subject(),
                    view.preview(), view.body(), view.receivedAt(), view.at(), view.isRead(),
                    view.handled(), view.handledAt(), view.handledNote(), view.kind(),
                    view.association(), view.matchedBy(), view.inReplyTo(), view.messageId(),
                    view.hasAnalysis(), view.rfqId(), view.suppressed(), view.suppressedReason(),
                    thread, company, contact, null);
        }
    }

    /** 已读结果（POST /emails/{id}/read）。 */
    public record InboxReadResult(long id, boolean read) {
    }

    /** 已处理 / 重开请求（POST /emails/{id}/mark-handled）。handled 缺省为 true。 */
    public record InboxHandledRequest(Boolean handled, String note) {
    }

    /** 人工关联请求（POST /emails/{id}/resolve-association）。contactId 为 CRM 字符串 ID。 */
    public record InboxResolveRequest(Long companyId, String contactId, String note) {
    }

    /**
     * 同步台账视图（POST /emails/sync、GET /email-sync-tasks/{id}）。
     *
     * <p>{@code new} 是 Java 关键字，record 组件用 {@code newCount} 承载并用 {@code @JsonProperty}
     * 输出为前端约定的 {@code new}。
     */
    public record EmailSyncTaskView(String id, Long accountId, String status, Long startedAt,
                                    Long finishedAt, String folder, long fromUid, int found,
                                    @com.fasterxml.jackson.annotation.JsonProperty("new") int newCount,
                                    int matched, int unmatched, int auto, int bounces,
                                    int duplicates) {
    }

}
