package com.pcb.leadintelligence.email.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.email.domain.EmailAccount;
import com.pcb.leadintelligence.email.domain.EmailImapSyncState;
import com.pcb.leadintelligence.email.domain.EmailInboxMessage;
import com.pcb.leadintelligence.email.domain.EmailSendJob;
import com.pcb.leadintelligence.email.domain.EmailSyncTask;
import com.pcb.leadintelligence.email.dto.EmailDtos.EmailSyncTaskView;
import com.pcb.leadintelligence.email.imap.AccountCredentials;
import com.pcb.leadintelligence.email.imap.InboundEnvelope;
import com.pcb.leadintelligence.email.imap.MailboxClient;
import com.pcb.leadintelligence.email.mapper.EmailAccountMapper;
import com.pcb.leadintelligence.email.mapper.EmailImapSyncStateMapper;
import com.pcb.leadintelligence.email.mapper.EmailInboxMessageMapper;
import com.pcb.leadintelligence.email.mapper.EmailSendJobMapper;
import com.pcb.leadintelligence.email.mapper.EmailSyncTaskMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.settings.service.CredentialVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * IMAP 收件同步（J14，API-12.01/12.02）。
 *
 * <p>一次同步的处理链（每封消息）：
 * <ol>
 *   <li><b>去重</b>：同一 (account, uidValidity, uid) 或同一 (owner, messageId) 已存在 →
 *       {@code duplicates+1}，不写任何行（重复读取只让计数变大，行数不变）；</li>
 *   <li><b>分类</b>：Auto-Submitted/X-Autoreply/自动回复主题 → AUTO_REPLY；
 *       multipart/report、退信主题、空 Return-Path → BOUNCE；其余 REPLY；</li>
 *   <li><b>抑制</b>：正文/头有退订意图 → UNSUBSCRIBED 抑制并把消息标记 suppressed；
 *       BOUNCE → 对 DSN Final-Recipient（缺失回落发件地址）写 BOUNCED 抑制；</li>
 *   <li><b>关联</b>：REPLY 先用 In-Reply-To 再用 References 命中 email_send_jobs.message_id
 *       （仅 ACCEPTED/UNKNOWN）→ MATCHED；命中多个候选或只有主题相似 → UNMATCHED/ambiguous；
 *       无证据 → UNMATCHED/none。BOUNCE 不进入 matched；</li>
 *   <li><b>台账</b>：email_sync_tasks 记录 found/new/matched/unmatched/auto/bounces/duplicates；
 *       异常置 FAILED 并保留 error；游标只在整批处理完成后推进。</li>
 * </ol>
 *
 * <p>整个同步是幂等的：重复调用同一批消息只增加 duplicates 计数。
 */
@Service
public class ImapSyncService {

    private static final Logger log = LoggerFactory.getLogger(ImapSyncService.class);

    private static final String FOLDER = "INBOX";
    private static final String SOURCE_IMAP = "IMAP";
    private static final int MAX_PREVIEW = 512;
    private static final int MAX_BODY = 20_000;
    private static final int MAX_SUBJECT = 998;

    private final EmailAccountMapper accountMapper;
    private final EmailImapSyncStateMapper syncStateMapper;
    private final EmailSyncTaskMapper syncTaskMapper;
    private final EmailInboxMessageMapper inboxMapper;
    private final EmailSendJobMapper sendJobMapper;
    private final EmailSuppressionService suppressionService;
    private final MailboxClient mailboxClient;
    private final CredentialVaultService vaultService;

    public ImapSyncService(EmailAccountMapper accountMapper,
                           EmailImapSyncStateMapper syncStateMapper,
                           EmailSyncTaskMapper syncTaskMapper,
                           EmailInboxMessageMapper inboxMapper,
                           EmailSendJobMapper sendJobMapper,
                           EmailSuppressionService suppressionService,
                           MailboxClient mailboxClient,
                           CredentialVaultService vaultService) {
        this.accountMapper = accountMapper;
        this.syncStateMapper = syncStateMapper;
        this.syncTaskMapper = syncTaskMapper;
        this.inboxMapper = inboxMapper;
        this.sendJobMapper = sendJobMapper;
        this.suppressionService = suppressionService;
        this.mailboxClient = mailboxClient;
        this.vaultService = vaultService;
    }

    /**
     * 同步收件箱：accountId 为空时对全部启用的 IMAP 账号同步。
     *
     * @return 本次执行完的任务台账（同步执行，返回即终态）；无启用账号返回空列表
     */
    public List<EmailSyncTaskView> sync(long ownerId, Long accountId) {
        List<EmailAccount> accounts;
        if (accountId == null) {
            accounts = accountMapper.findImapEnabled(ownerId);
        } else {
            EmailAccount account = accountMapper.findById(ownerId, accountId);
            if (account == null) {
                throw new BusinessException(ErrorKey.NOT_FOUND, "邮箱账号不存在: " + accountId);
            }
            if (Boolean.FALSE.equals(account.getEnabled())) {
                throw new BusinessException(ErrorKey.STATE_CONFLICT, "邮箱账号已禁用，不能同步收件: "
                        + accountId);
            }
            accounts = List.of(account);
        }
        List<EmailSyncTaskView> tasks = new ArrayList<>(accounts.size());
        for (EmailAccount account : accounts) {
            tasks.add(syncAccount(ownerId, account));
        }
        return tasks;
    }

    /** 单条同步台账（GET /email-sync-tasks/{id}）。 */
    public EmailSyncTaskView task(long ownerId, long id) {
        EmailSyncTask task = syncTaskMapper.findById(ownerId, id);
        if (task == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "同步任务不存在: " + id);
        }
        return toView(task);
    }

    // ---------------------------------------------------------------------
    // 单账号同步
    // ---------------------------------------------------------------------

    private EmailSyncTaskView syncAccount(long ownerId, EmailAccount account) {
        EmailImapSyncState state = loadState(ownerId, account.getId());
        EmailSyncTask task = new EmailSyncTask();
        task.setId(IdWorker.getId());
        task.setOwnerId(ownerId);
        task.setAccountId(account.getId());
        task.setStatus("RUNNING");
        task.setFolder(FOLDER);
        task.setFromUid(state.getLastUid() == null ? 0L : state.getLastUid());
        task.setFound(0);
        task.setNewCount(0);
        task.setMatched(0);
        task.setUnmatched(0);
        task.setAuto(0);
        task.setBounces(0);
        task.setDuplicates(0);
        syncTaskMapper.insertTask(task);

        Counters counters = new Counters();
        long lastUid = task.getFromUid();
        try {
            AccountCredentials credentials = credentials(ownerId, account);
            long uidValidity = mailboxClient.getUidValidity(credentials, FOLDER);
            if (state.getUidValidity() != null && state.getUidValidity() != uidValidity) {
                // 服务器重建了邮箱：UID 空间已失效，必须从头重读（靠唯一索引去重）。
                log.info("IMAP UIDVALIDITY 变化，重置游标 owner={} account={} {} -> {}",
                        ownerId, account.getId(), state.getUidValidity(), uidValidity);
                lastUid = 0;
                task.setFromUid(0L);
            }
            List<InboundEnvelope> envelopes = mailboxClient.fetchSince(credentials, FOLDER, lastUid);
            counters.found = envelopes.size();
            long maxUid = lastUid;
            for (InboundEnvelope envelope : envelopes) {
                maxUid = Math.max(maxUid, envelope.uid());
                ingest(ownerId, account, uidValidity, envelope, counters);
            }
            syncStateMapper.advance(ownerId, account.getId(), FOLDER, uidValidity, maxUid);
            accountMapper.touchLastSync(ownerId, account.getId());
            task.setStatus("COMPLETED");
        } catch (RuntimeException ex) {
            // 已写入的消息保持（部分成功可重跑），台账记 FAILED 与可读原因。
            task.setStatus("FAILED");
            task.setError(truncate(ex.getMessage() == null ? ex.getClass().getSimpleName()
                    : ex.getMessage(), 512));
            log.warn("IMAP 同步失败 owner={} account={} reason={}",
                    ownerId, account.getId(), ex.getMessage());
        }
        task.setFound(counters.found);
        task.setNewCount(counters.created);
        task.setMatched(counters.matched);
        task.setUnmatched(counters.unmatched);
        task.setAuto(counters.auto);
        task.setBounces(counters.bounces);
        task.setDuplicates(counters.duplicates);
        syncTaskMapper.finish(task);
        return toView(task);
    }

    private EmailImapSyncState loadState(long ownerId, long accountId) {
        EmailImapSyncState state = syncStateMapper.find(ownerId, accountId, FOLDER);
        if (state != null) {
            return state;
        }
        state = new EmailImapSyncState();
        state.setId(IdWorker.getId());
        state.setOwnerId(ownerId);
        state.setAccountId(accountId);
        state.setFolder(FOLDER);
        state.setLastUid(0L);
        syncStateMapper.insert(state);
        return state;
    }

    /** 口令解密复用 J10 的凭据边界（scope=imap，reference_key=account:{id}）。 */
    private AccountCredentials credentials(long ownerId, EmailAccount account) {
        String password = vaultService.reveal(ownerId, "imap", "account:" + account.getId());
        return new AccountCredentials(account.getImapHost(),
                account.getImapPort() == null ? 993 : account.getImapPort(),
                account.getImapSecurity(), account.getImapUsername(), password);
    }

    // ---------------------------------------------------------------------
    // 单封消息处理
    // ---------------------------------------------------------------------

    private void ingest(long ownerId, EmailAccount account, long uidValidity,
                        InboundEnvelope envelope, Counters counters) {
        String messageId = messageIdOf(envelope, account.getId(), uidValidity);
        if (inboxMapper.countExisting(ownerId, account.getId(), uidValidity, envelope.uid(),
                messageId) > 0) {
            counters.duplicates++;
            return;
        }
        String kind = classify(envelope);
        EmailInboxMessage row = new EmailInboxMessage();
        row.setOwnerId(ownerId);
        row.setAccountId(account.getId());
        row.setUid(envelope.uid());
        row.setUidValidity(uidValidity);
        row.setMessageId(messageId);
        row.setInReplyTo(truncate(normalizeMessageId(envelope.inReplyTo()), 255));
        row.setReferencesHeader(envelope.references());
        row.setDirection("INBOUND");
        row.setKind(kind);
        row.setFromName(truncate(envelope.fromName(), 255));
        row.setFromEmail(envelope.fromEmail());
        row.setToEmail(envelope.toEmail());
        row.setSubject(truncate(envelope.subject(), MAX_SUBJECT));
        row.setBody(truncate(envelope.body(), MAX_BODY));
        row.setPreview(preview(envelope));
        row.setStatus("UNHANDLED");
        row.setReceivedAt(envelope.receivedAt() == null ? OffsetDateTime.now(ZoneOffset.UTC)
                : envelope.receivedAt());
        row.setSuppressed(false);

        if ("BOUNCE".equals(kind)) {
            row.setAssociation("UNMATCHED");
            row.setMatchedBy("none");
            counters.bounces++;
            String recipient = firstNonBlank(envelope.finalRecipient(), envelope.fromEmail());
            if (recipient != null) {
                suppressionService.recordInboundSuppression(ownerId, recipient, "BOUNCED",
                        SOURCE_IMAP, "message_id=" + messageId);
            }
        } else {
            if (isUnsubscribe(envelope)) {
                // 退订：形成持久抑制证据，并把消息本身标记为已抑制（前端醒目提示）。
                suppressionService.recordInboundSuppression(ownerId, envelope.fromEmail(),
                        "UNSUBSCRIBED", SOURCE_IMAP, "message_id=" + messageId);
                row.setSuppressed(true);
                row.setSuppressedReason("UNSUBSCRIBED");
            }
            MatchResult match = match(ownerId, envelope);
            row.setAssociation(match.association());
            row.setMatchedBy(match.matchedBy());
            if (match.job() != null) {
                row.setMatchedSendJobId(match.job().getId());
                row.setCompanyId(match.job().getCompanyId());
                row.setContactId(match.job().getContactId());
            }
            if ("MATCHED".equals(match.association())) {
                counters.matched++;
            } else if ("REPLY".equals(kind)) {
                // 自动回复不计入「未匹配回复」统计：它们不需要人工关联。
                counters.unmatched++;
            }
        }
        if ("AUTO_REPLY".equals(kind)) {
            counters.auto++;
        }
        inboxMapper.insert(row);
        counters.created++;
    }

    /** 分类：自动回复优先（老客户端的 X-Autoreply 也算），其次退信，最后正常回复。 */
    private String classify(InboundEnvelope envelope) {
        String auto = lower(envelope.autoSubmitted());
        String subject = lower(envelope.subject());
        if (auto.contains("auto-replied") || auto.contains("auto-generated")
                || auto.contains("auto-notified")
                || subject.startsWith("auto:") || subject.contains("automatic reply")
                || subject.contains("out of office") || subject.contains("自动回复")) {
            return "AUTO_REPLY";
        }
        String contentType = lower(envelope.contentType());
        if (contentType.contains("multipart/report") || contentType.contains("delivery-status")
                || envelope.nullSender()
                || subject.contains("undelivered") || subject.contains("mail delivery failed")
                || subject.contains("delivery status notification") || subject.contains("退信")) {
            return "BOUNCE";
        }
        return "REPLY";
    }

    /** 退订意图：List-Unsubscribe 头存在，或正文含 unsubscribe / 退订。 */
    private boolean isUnsubscribe(InboundEnvelope envelope) {
        if (envelope.listUnsubscribe() != null && !envelope.listUnsubscribe().isBlank()) {
            return true;
        }
        String body = lower(envelope.body());
        return body.contains("unsubscribe") || body.contains("退订");
    }

    /**
     * 回复归属：In-Reply-To → References → （仅主题相似 = 歧义）。
     *
     * <p>证据只来自 Message-ID 链；主题相同只说明「可能是这一串」，因此记为 ambiguous
     * 而不是 MATCHED——宁可让 Owner 人工关联一次，也不把回复率算高。
     */
    private MatchResult match(long ownerId, InboundEnvelope envelope) {
        String inReplyTo = normalizeMessageId(envelope.inReplyTo());
        Set<String> ids = new LinkedHashSet<>();
        if (inReplyTo != null) {
            ids.add(inReplyTo);
        }
        for (String reference : references(envelope.references())) {
            ids.add(reference);
        }
        if (!ids.isEmpty()) {
            List<EmailSendJob> jobs = sendJobMapper.findByMessageIds(ownerId, new ArrayList<>(ids));
            if (jobs.size() == 1) {
                EmailSendJob job = jobs.get(0);
                String matchedBy = inReplyTo != null
                        && normalizeMessageId(job.getMessageId()) != null
                        && normalizeMessageId(job.getMessageId()).equalsIgnoreCase(inReplyTo)
                        ? "message-id" : "references";
                return new MatchResult("MATCHED", matchedBy, job);
            }
            if (jobs.size() > 1) {
                return new MatchResult("UNMATCHED", "ambiguous", null);
            }
        }
        String subject = normalizeSubject(envelope.subject());
        if (subject != null && envelope.fromEmail() != null) {
            List<EmailSendJob> candidates = sendJobMapper.findReplyCandidatesBySubject(
                    ownerId, subject, envelope.fromEmail());
            if (!candidates.isEmpty()) {
                return new MatchResult("UNMATCHED", "ambiguous", null);
            }
        }
        return new MatchResult("UNMATCHED", "none", null);
    }

    // ---------------------------------------------------------------------
    // 内部工具
    // ---------------------------------------------------------------------

    /** Message-ID 缺失时用 UID 生成确定性标识：重读同一条消息仍能去重。 */
    private String messageIdOf(InboundEnvelope envelope, long accountId, long uidValidity) {
        String messageId = normalizeMessageId(envelope.messageId());
        if (messageId != null) {
            return truncate(messageId, 255);
        }
        return "<imap-" + accountId + "-" + uidValidity + "-" + envelope.uid() + "@localhost>";
    }

    /** 去掉尖括号与首尾空白（发信作业存的是带尖括号的稳定 Message-ID）。 */
    private String normalizeMessageId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith("<")) {
            value = value.substring(1);
        }
        if (value.endsWith(">")) {
            value = value.substring(0, value.length() - 1);
        }
        return value.isBlank() ? null : value.trim();
    }

    /** References 头：空格分隔的 Message-ID 列表，逐个规范化。 */
    private List<String> references(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String token : raw.trim().split("\\s+")) {
            String normalized = normalizeMessageId(token);
            if (normalized != null) {
                result.add(normalized);
            }
        }
        return result;
    }

    /** 主题归一：去掉 Re:/Fwd:/AW:/答复: 之类的回复前缀后比较。 */
    private String normalizeSubject(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        String previous;
        do {
            previous = value;
            value = value.replaceFirst("(?i)^\\s*(re|fw|fwd|aw|sv|答复|回复)\\s*:\\s*", "");
        } while (!value.equals(previous) && !value.isBlank());
        return value.isBlank() ? null : value;
    }

    private String preview(InboundEnvelope envelope) {
        String body = envelope.body() == null ? "" : envelope.body().replaceAll("\\s+", " ").trim();
        if (body.isBlank()) {
            return null;
        }
        return body.length() > MAX_PREVIEW ? body.substring(0, MAX_PREVIEW) : body;
    }

    private String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.trim();
        }
        return second != null && !second.isBlank() ? second.trim() : null;
    }

    private String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private EmailSyncTaskView toView(EmailSyncTask task) {
        return new EmailSyncTaskView(String.valueOf(task.getId()), task.getAccountId(),
                task.getStatus(),
                task.getStartedAt() == null ? null : task.getStartedAt().toInstant().toEpochMilli(),
                task.getFinishedAt() == null ? null : task.getFinishedAt().toInstant().toEpochMilli(),
                task.getFolder(),
                task.getFromUid() == null ? 0L : task.getFromUid(),
                task.getFound() == null ? 0 : task.getFound(),
                task.getNewCount() == null ? 0 : task.getNewCount(),
                task.getMatched() == null ? 0 : task.getMatched(),
                task.getUnmatched() == null ? 0 : task.getUnmatched(),
                task.getAuto() == null ? 0 : task.getAuto(),
                task.getBounces() == null ? 0 : task.getBounces(),
                task.getDuplicates() == null ? 0 : task.getDuplicates());
    }

    /** 单次同步的计数（只在内存累计，结束一次写库）。 */
    private static final class Counters {
        private int found;
        private int created;
        private int matched;
        private int unmatched;
        private int auto;
        private int bounces;
        private int duplicates;
    }

    /** 关联结论（MATCHED 时带命中的发信作业，用于回填公司与联系人）。 */
    private record MatchResult(String association, String matchedBy, EmailSendJob job) {
    }
}
