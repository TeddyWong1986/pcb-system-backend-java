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

    /** 账号视图（GET /email-accounts、保存结果）。永不包含口令。 */
    public record EmailAccountView(long id, String accountName, String emailAddress,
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

    /** 模板视图：variables 从正文提取；history 为版本账本。 */
    public record EmailTemplateView(long id, String templateName, String category, String language,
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

    /** 保存结果：版本号与本次变更字段（changed）。 */
    public record TemplateSaveResult(long id, int version, List<String> changed,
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

    /** 预览结果：missing 为未替换变量，unknown 为无法解析的引用。 */
    public record EmailPreviewResult(long previewId, String fingerprint, String subject,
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

    /** 发送作业视图（列表/详情；checks 为预检快照，events 为审计事件）。 */
    public record SendJobView(long id, Long campaignId, long accountId, long companyId,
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
                              boolean bounced, OffsetDateTime sentAt) {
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
}
