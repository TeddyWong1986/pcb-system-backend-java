package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountDeleteResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountEnabledResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountSaveResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.AccountTestResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountCreateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountUpdateRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailAccountView;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.settings.service.CredentialVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 邮箱账号服务（J13，API-10.01）：CRUD、逐协议试连、启停、删除。
 *
 * <p>凭据边界（复用 J10）：SMTP/IMAP 口令经 {@link CredentialVaultService} 加密落
 * {@code credential_vault}（scope=smtp/imap，reference_key=account:{id}）；响应只回
 * credentialHint（末 4 位）。口令字段为 null/空 = 不改动已存凭据（写-only 语义）。
 *
 * <p>试连（MailProbeService）真实发起 SMTP/IMAP 连接并分类错误（Q-17）；改过 SMTP/IMAP
 * 配置的保存结果带 {@code retestRequired=true}，Chrome 必须重新试连后才可批准发送。
 */
@Service
public class EmailAccountService {

    private static final Logger log = LoggerFactory.getLogger(EmailAccountService.class);

    private final EmailAccountMapper accountMapper;
    private final EmailSendJobMapper sendJobMapper;
    private final MailProbeService probeService;
    private final CredentialVaultService vaultService;

    public EmailAccountService(EmailAccountMapper accountMapper,
                               EmailSendJobMapper sendJobMapper,
                               MailProbeService probeService,
                               CredentialVaultService vaultService) {
        this.accountMapper = accountMapper;
        this.sendJobMapper = sendJobMapper;
        this.probeService = probeService;
        this.vaultService = vaultService;
    }

    /** 分页列表（API-10.01，带 credentialHint 与 checkpoint）。 */
    public List<EmailAccountView> list(long ownerId, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        return accountMapper.findPage(ownerId, size, offset).stream()
                .map(this::toView)
                .toList();
    }

    /** 详情。 */
    public EmailAccountView get(long ownerId, long id) {
        return toView(requireOwned(ownerId, id));
    }

    /** 新建账号：口令非空才写凭据库；SMTP 必填、IMAP 可选。 */
    public AccountSaveResult create(long ownerId, EmailAccountCreateRequest request) {
        probeService.requireValidAddress(request.emailAddress());
        EmailAccount account = new EmailAccount();
        account.setOwnerId(ownerId);
        account.setAccountName(request.accountName());
        account.setEmailAddress(request.emailAddress());
        account.setSenderName(request.senderName());
        account.setAuthType(request.authType() == null ? "App password" : request.authType());
        account.setSmtpHost(request.smtpHost());
        account.setSmtpPort(request.smtpPort());
        account.setSmtpSecurity(request.smtpSecurity());
        account.setSmtpUsername(request.smtpUsername());
        account.setImapHost(request.imapHost());
        account.setImapPort(request.imapPort());
        account.setImapSecurity(request.imapSecurity());
        account.setImapUsername(request.imapUsername());
        account.setDailyLimit(request.dailyLimit());
        account.setEnabled(request.enabled() == null || request.enabled());
        // 库内默认值（sent_today/queued=0、状态 NOT_TESTED）在 insert 后不回填实体，
        // 显式置默认值，避免视图序列化时拆箱 NPE。
        account.setSentToday(0);
        account.setQueued(0);
        account.setSmtpStatus("NOT_TESTED");
        account.setImapStatus("NOT_TESTED");
        accountMapper.insert(account);
        persistCredentials(ownerId, account, request.smtpPassword(), request.imapPassword());
        log.info("邮箱账号已创建 owner={} id={} name={}（口令已加密入库，未回显）",
                ownerId, account.getId(), account.getAccountName());
        return new AccountSaveResult(toView(account), false);
    }

    /**
     * 更新账号：null 字段保持原值；SMTP/IMAP 配置或口令变化 → retestRequired=true。
     * 口令为空 = 不改动已存凭据。
     */
    public AccountSaveResult update(long ownerId, long id, EmailAccountUpdateRequest request) {
        EmailAccount account = requireOwned(ownerId, id);
        boolean configChanged = applyUpdate(account, request);
        accountMapper.update(account);
        persistCredentials(ownerId, account, request.smtpPassword(), request.imapPassword());
        log.info("邮箱账号已更新 owner={} id={} configChanged={}", ownerId, id, configChanged);
        return new AccountSaveResult(toView(requireOwned(ownerId, id)), configChanged);
    }

    /**
     * 逐协议试连（Q-17：连接、认证与 TLS 错误分别可诊断；不发送邮件）。
     * protocol 可为 smtp/imap/both。未配置 IMAP 时只测 SMTP；未配置 SMTP 时只测 IMAP。
     */
    public List<AccountTestResult> test(long ownerId, long id, String protocol) {
        EmailAccount account = requireOwned(ownerId, id);
        List<AccountTestResult> results = probe(account, protocol);
        OffsetDateTime now = OffsetDateTime.now();
        for (AccountTestResult result : results) {
            String column = "imap".equalsIgnoreCase(result.protocol()) ? "imap" : "smtp";
            accountMapper.updateTestResult(ownerId, id,
                    column + "_status", column + "_message",
                    result.status(), result.message());
        }
        log.info("邮箱账号试连完成 owner={} id={} protocol={} results={}", ownerId, id,
                protocol, results.stream().map(r -> r.protocol() + ":" + r.status()).toList());
        return results;
    }

    /** 启用/禁用：禁用时暂停该账号全部 QUEUED 作业（PAUSED）。 */
    public AccountEnabledResult setEnabled(long ownerId, long id, boolean enabled) {
        EmailAccount account = requireOwned(ownerId, id);
        if (account.getEnabled() != enabled) {
            accountMapper.updateEnabled(ownerId, id, enabled);
        }
        int pausedJobs = 0;
        if (!enabled) {
            pausedJobs = pauseQueuedJobs(ownerId, id);
        }
        log.info("邮箱账号启停 owner={} id={} enabled={} pausedJobs={}", ownerId, id, enabled, pausedJobs);
        return new AccountEnabledResult(toView(requireOwned(ownerId, id)), enabled, pausedJobs);
    }

    /** 删除账号：账号下存在任意状态发送作业时拒绝（409 STATE_CONFLICT，FK RESTRICT 兜底）。 */
    public AccountDeleteResult delete(long ownerId, long id) {
        EmailAccount account = requireOwned(ownerId, id);
        if (!accountMapper.findAnyJob(ownerId, id).isEmpty()) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.STATE_CONFLICT,
                    "邮箱账号仍有发送作业（任意状态），请先取消作业再删除");
        }
        accountMapper.delete(ownerId, id);
        log.info("邮箱账号已删除 owner={} id={}", ownerId, id);
        return new AccountDeleteResult(true, false);
    }

    // ---------------------------------------------------------------------
    // 内部
    // ---------------------------------------------------------------------

    /** 执行试连并组装结果；both 时两个协议都测。 */
    private List<AccountTestResult> probe(EmailAccount account, String protocol) {
        boolean both = protocol == null || "both".equalsIgnoreCase(protocol);
        String smtpPassword = both || "smtp".equalsIgnoreCase(protocol)
                ? vaultService.reveal(account.getOwnerId(), "smtp", referenceKey(account.getId()))
                : null;
        String imapPassword = both || "imap".equalsIgnoreCase(protocol)
                ? vaultService.reveal(account.getOwnerId(), "imap", referenceKey(account.getId()))
                : null;
        java.util.List<AccountTestResult> results = new java.util.ArrayList<>();
        boolean wantSmtp = both || "smtp".equalsIgnoreCase(protocol);
        boolean wantImap = both || "imap".equalsIgnoreCase(protocol);
        if (wantSmtp && account.getSmtpHost() != null && !account.getSmtpHost().isBlank()) {
            MailProbeService.ProbeResult result = probeService.probeSmtp(account, smtpPassword);
            results.add(new AccountTestResult("smtp", result.status(), result.message(), toView(account)));
        }
        if (wantImap && account.getImapHost() != null && !account.getImapHost().isBlank()) {
            MailProbeService.ProbeResult result = probeService.probeImap(account, imapPassword);
            results.add(new AccountTestResult("imap", result.status(), result.message(), toView(account)));
        }
        return results;
    }

    /** 部分更新并返回「SMTP/IMAP 配置是否变化」。 */
    private boolean applyUpdate(EmailAccount account, EmailAccountUpdateRequest request) {
        boolean configChanged = false;
        if (request.accountName() != null && !request.accountName().equals(account.getAccountName())) {
            account.setAccountName(request.accountName());
            configChanged = true;
        }
        if (request.emailAddress() != null && !request.emailAddress().equals(account.getEmailAddress())) {
            probeService.requireValidAddress(request.emailAddress());
            account.setEmailAddress(request.emailAddress());
            configChanged = true;
        }
        if (request.senderName() != null) {
            account.setSenderName(request.senderName());
        }
        if (request.smtpHost() != null && !request.smtpHost().equals(account.getSmtpHost())) {
            account.setSmtpHost(request.smtpHost());
            configChanged = true;
        }
        if (request.smtpPort() != null && request.smtpPort() != account.getSmtpPort()) {
            account.setSmtpPort(request.smtpPort());
            configChanged = true;
        }
        if (request.smtpSecurity() != null && !request.smtpSecurity().equals(account.getSmtpSecurity())) {
            account.setSmtpSecurity(request.smtpSecurity());
            configChanged = true;
        }
        if (request.smtpUsername() != null) {
            account.setSmtpUsername(request.smtpUsername());
        }
        if (request.imapHost() != null && !request.imapHost().equals(account.getImapHost())) {
            account.setImapHost(request.imapHost());
            configChanged = true;
        }
        if (request.imapPort() != null && request.imapPort() != account.getImapPort()) {
            account.setImapPort(request.imapPort());
            configChanged = true;
        }
        if (request.imapSecurity() != null && !request.imapSecurity().equals(account.getImapSecurity())) {
            account.setImapSecurity(request.imapSecurity());
            configChanged = true;
        }
        if (request.imapUsername() != null) {
            account.setImapUsername(request.imapUsername());
        }
        if (request.dailyLimit() != null && request.dailyLimit() != account.getDailyLimit()) {
            account.setDailyLimit(request.dailyLimit());
        }
        if (request.enabled() != null && request.enabled() != account.getEnabled()) {
            account.setEnabled(request.enabled());
        }
        if (request.authType() != null) {
            account.setAuthType(request.authType());
        }
        return configChanged;
    }

    /** 口令非空才写凭据库；SMTP/IMAP 各自独立 scope。 */
    private void persistCredentials(long ownerId, EmailAccount account,
                                    String smtpPassword, String imapPassword) {
        if (smtpPassword != null && !smtpPassword.isBlank()) {
            vaultService.store(ownerId, "smtp", referenceKey(account.getId()), smtpPassword);
        }
        if (imapPassword != null && !imapPassword.isBlank()) {
            vaultService.store(ownerId, "imap", referenceKey(account.getId()), imapPassword);
        }
    }

    /** 凭据库引用键：account:{id}（与 V11 迁移注释一致）。 */
    private String referenceKey(long accountId) {
        return "account:" + accountId;
    }

    /** 暂停该账号全部 QUEUED 作业（置 PAUSED，返回作业数）。 */
    private int pauseQueuedJobs(long ownerId, long accountId) {
        List<EmailAccountMapper.PausedJobRef> jobs = accountMapper.findQueuedJobs(ownerId, accountId);
        if (jobs.isEmpty()) {
            return 0;
        }
        for (EmailAccountMapper.PausedJobRef job : jobs) {
            sendJobMapper.pauseJob(ownerId, job.id());
        }
        return jobs.size();
    }

    private EmailAccount requireOwned(long ownerId, long id) {
        EmailAccount account = accountMapper.findById(ownerId, id);
        if (account == null) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.NOT_FOUND, "邮箱账号不存在: " + id);
        }
        return account;
    }

    /** 实体 → 视图（credentialHint 只回末 4 位；永不包含口令）。 */
    private EmailAccountView toView(EmailAccount account) {
        return new EmailAccountView(
                String.valueOf(account.getId()), account.getAccountName(), account.getEmailAddress(),
                account.getSenderName(), account.getAuthType(),
                account.getSmtpHost(), account.getSmtpPort(), account.getSmtpSecurity(),
                account.getImapHost(), account.getImapPort(), account.getImapSecurity(),
                account.getSmtpUsername(), account.getDailyLimit(), account.getSentToday(),
                account.getQueued(), account.getSmtpStatus(), account.getImapStatus(),
                account.getSmtpMessage(), account.getImapMessage(),
                account.getEnabled(), account.getLastTestAt(), account.getLastSyncAt(),
                account.getCreatedAt(),
                vaultService.maskedHint(account.getOwnerId(), "smtp", referenceKey(account.getId())),
                parseCheckpoint(account.getCheckpoint()));
    }

    /** checkpoint JSONB 字符串 → Map（解析失败回空 Map，不阻断视图）。 */
    private java.util.Map<String, Object> parseCheckpoint(String json) {
        if (json == null || json.isBlank()) {
            return java.util.Map.of();
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(json, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {
                    });
        } catch (Exception ex) {
            return java.util.Map.of();
        }
    }
}
