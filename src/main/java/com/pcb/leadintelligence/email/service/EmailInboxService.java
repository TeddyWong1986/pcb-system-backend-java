package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxCompanyView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxContactView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxHandledRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxMailDetailView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxMessageView;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxPage;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxReadResult;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxResolveRequest;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxStats;
import com.pcb.leadintelligence.email.dto.EmailDtos.InboxThreadItem;
import com.pcb.leadintelligence.email.mapper.EmailInboxMessageMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 收件箱查询与人工处置（J14，API-12.01/12.03/12.04）。
 *
 * <p>职责边界：本服务只读/改 {@code email_inbox_messages} 的展示与人工标注状态
 * （已读、已处理、人工关联），IMAP 写入由 {@link ImapSyncService} 负责。
 *
 * <p>越权一律 404（隐藏资源存在性）；状态冲突（重复标记已处理）409；参数校验失败 422。
 */
@Service
public class EmailInboxService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private static final Set<String> FILTERS = Set.of("ALL", "UNHANDLED", "UNMATCHED", "UNREAD", "SYSTEM");

    private static final int MAX_PAGE_SIZE = 100;

    private final EmailInboxMessageMapper inboxMapper;
    private final CompanyMapper companyMapper;
    private final ContactMapper contactMapper;

    public EmailInboxService(EmailInboxMessageMapper inboxMapper, CompanyMapper companyMapper,
                             ContactMapper contactMapper) {
        this.inboxMapper = inboxMapper;
        this.companyMapper = companyMapper;
        this.contactMapper = contactMapper;
    }

    /** 列表（filter 五档 + keyword 模糊发件人/主题/预览）。 */
    public InboxPage list(long ownerId, int page, int size, String filter, String keyword) {
        int safePage = Math.max(page, 1);
        int safeSize = size < 1 || size > MAX_PAGE_SIZE ? 20 : size;
        String safeFilter = normalizeFilter(filter);
        String safeKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        List<InboxMessageView> records = new ArrayList<>();
        for (EmailInboxMessageMapper.InboxRow row : inboxMapper.findPage(ownerId, safeFilter,
                safeKeyword, (safePage - 1) * safeSize, safeSize)) {
            records.add(toView(row));
        }
        long total = inboxMapper.countPage(ownerId, safeFilter, safeKeyword);
        return new InboxPage(records, total, safePage, safeSize, stats(ownerId));
    }

    /** 详情：行字段 + 线程 + 公司/联系人摘要。 */
    public InboxMailDetailView detail(long ownerId, long id) {
        EmailInboxMessageMapper.InboxRow row = requireRow(ownerId, id);
        List<InboxThreadItem> thread = new ArrayList<>();
        for (EmailInboxMessageMapper.ThreadRow item : inboxMapper.findThreadInbound(ownerId, id,
                normalize(row.messageId()), normalize(row.inReplyTo()), row.companyId(),
                row.contactId(), 10)) {
            thread.add(toThreadItem(item));
        }
        for (EmailInboxMessageMapper.ThreadRow item : inboxMapper.findThreadOutbound(ownerId,
                normalize(row.inReplyTo()), row.companyId(), 10)) {
            thread.add(toThreadItem(item));
        }
        thread.sort(Comparator.comparingLong(InboxThreadItem::at).reversed());
        List<InboxThreadItem> limited = thread.size() > 10 ? thread.subList(0, 10) : thread;
        return InboxMailDetailView.of(toView(row), List.copyOf(limited),
                company(ownerId, row.companyId()), contact(ownerId, row.contactId()));
    }

    /** 标记已读（幂等：首次已读时间不会被覆盖）。 */
    public InboxReadResult markRead(long ownerId, long id) {
        requireRow(ownerId, id);
        inboxMapper.markRead(ownerId, id);
        return new InboxReadResult(id, true);
    }

    /**
     * 已处理 / 重开。
     *
     * <p>{@code handled=false} 是「重开」（清空处理时间与备注）；对已处理消息重复标记 true
     * 是状态冲突（409），避免前端重复点击覆盖首次处理时间与备注。
     */
    public InboxMessageView markHandled(long ownerId, long id, InboxHandledRequest request) {
        EmailInboxMessageMapper.InboxRow row = requireRow(ownerId, id);
        boolean handled = request == null || request.handled() == null || request.handled();
        if (handled) {
            if ("HANDLED".equals(row.status())) {
                throw new BusinessException(ErrorKey.STATE_CONFLICT,
                        "该回复已处理，请勿重复标记（重开需显式 handled=false）");
            }
            String note = request == null ? null : trimToNull(request.note(), 255);
            inboxMapper.markHandled(ownerId, id, "HANDLED", true, note);
        } else {
            inboxMapper.markHandled(ownerId, id, "UNHANDLED", false, null);
        }
        return toView(requireRow(ownerId, id));
    }

    /**
     * 人工关联：association=MANUAL、matched_by=manual，回填公司与联系人。
     *
     * <p>不自动把消息置为已处理——关联与处理是两件事，处理状态由 mark-handled 决定。
     */
    public InboxMessageView resolveAssociation(long ownerId, long id, InboxResolveRequest request) {
        requireRow(ownerId, id);
        Long companyId = request == null ? null : request.companyId();
        if (companyId == null) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "必须选择关联公司（companyId）");
        }
        Company company = companyMapper.findById(ownerId, companyId);
        if (company == null) {
            // 跨 Owner 的公司与不存在的公司同码 404：不泄露其它 Owner 的资源存在性。
            throw new BusinessException(ErrorKey.NOT_FOUND, "公司不存在: " + companyId);
        }
        Long contactId = parseId(request.contactId());
        if (contactId != null) {
            Contact contact = contactMapper.findById(ownerId, contactId);
            if (contact == null || !companyId.equals(contact.getCompanyId())) {
                throw new BusinessException(ErrorKey.NOT_FOUND,
                        "联系人不存在或不属于该公司: " + request.contactId());
            }
        }
        inboxMapper.resolveAssociation(ownerId, id, companyId, contactId);
        return toView(requireRow(ownerId, id));
    }

    // ---------------------------------------------------------------------
    // 内部
    // ---------------------------------------------------------------------

    private InboxStats stats(long ownerId) {
        EmailInboxMessageMapper.StatsRow stats = inboxMapper.stats(ownerId);
        if (stats == null) {
            return new InboxStats(0, 0, 0, 0, 0);
        }
        return new InboxStats(stats.allCount(), stats.unread(), stats.unhandled(),
                stats.unmatched(), stats.system());
    }

    private EmailInboxMessageMapper.InboxRow requireRow(long ownerId, long id) {
        EmailInboxMessageMapper.InboxRow row = inboxMapper.findDetail(ownerId, id);
        if (row == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "邮件不存在: " + id);
        }
        return row;
    }

    private String normalizeFilter(String filter) {
        if (filter == null || filter.isBlank()) {
            return "ALL";
        }
        String upper = filter.trim().toUpperCase(Locale.ROOT);
        if (!FILTERS.contains(upper)) {
            throw new BusinessException(ErrorKey.UNSUPPORTED_FILTER, "不支持的收件箱过滤: " + filter);
        }
        return upper;
    }

    private InboxMessageView toView(EmailInboxMessageMapper.InboxRow row) {
        OffsetDateTime receivedAt = row.receivedAt();
        OffsetDateTime handledAt = row.handledAt();
        return new InboxMessageView(
                String.valueOf(row.id()), row.accountId(), row.accountName(), row.fromName(),
                row.fromEmail(), row.toEmail(), row.companyId(), row.companyName(),
                row.contactId() == null ? null : String.valueOf(row.contactId()), row.contactName(),
                row.subject(), row.preview(), row.body(),
                receivedAt == null ? null : receivedAt.format(ISO),
                receivedAt == null ? 0L : receivedAt.toInstant().toEpochMilli(),
                row.readAt() != null, "HANDLED".equals(row.status()),
                handledAt == null ? null : handledAt.format(ISO), row.handledNote(),
                row.kind(), row.association(), row.matchedBy(), row.inReplyTo(), row.messageId(),
                false, row.rfqId() == null ? null : String.valueOf(row.rfqId()),
                Boolean.TRUE.equals(row.suppressed()), row.suppressedReason());
    }

    private InboxThreadItem toThreadItem(EmailInboxMessageMapper.ThreadRow row) {
        return new InboxThreadItem(row.id(), row.direction(), row.kind(), row.subject(),
                row.at() == null ? 0L : row.at().toInstant().toEpochMilli(),
                row.fromAddr(), row.toAddr(), row.smtpStatus(), row.bounced(), row.body());
    }

    private InboxCompanyView company(long ownerId, Long companyId) {
        if (companyId == null) {
            return null;
        }
        Company company = companyMapper.findById(ownerId, companyId);
        if (company == null) {
            return null;
        }
        return new InboxCompanyView(company.getId(), company.getCompanyName(),
                company.getCountryCode(), company.getLeadStatus(), company.getLeadGrade(),
                company.getWebsite(), company.getArchivedAt() != null
                        || "archived".equals(company.getState()));
    }

    private InboxContactView contact(long ownerId, Long contactId) {
        if (contactId == null) {
            return null;
        }
        Contact contact = contactMapper.findById(ownerId, contactId);
        if (contact == null) {
            return null;
        }
        return new InboxContactView(String.valueOf(contact.getId()), contact.getFullName(),
                contact.getJobTitle(), contact.getEmail(), contact.getEmailStatus());
    }

    private Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "contactId 不是合法 ID: " + raw);
        }
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String trimToNull(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }
}
