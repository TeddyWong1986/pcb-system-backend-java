package com.pcb.leadintelligence.email.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code email_inbox_messages}（迁移 V11 + V20 + V22）：收件箱消息。
 *
 * <p>J14 扩展了 IMAP 身份（{@code accountId/uid/uidValidity}）、引用链
 * （{@code inReplyTo/referencesHeader}）、分类（{@code kind}）与关联结论
 * （{@code association/matchedBy/matchedSendJobId}），以及已读/已处理与抑制痕迹。
 *
 * <p>「已处理」以 {@code status=HANDLED} + {@code handledAt} 表达（重开回落 UNHANDLED），
 * {@code readAt} 与已处理相互独立：读过不等于处理过。
 */
@TableName("email_inbox_messages")
public class EmailInboxMessage {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ownerId;

    private Long accountId;

    /** IMAP UID（同一 uidValidity 内唯一）；手工/非 IMAP 行可为空。 */
    private Long uid;

    private Long uidValidity;

    private String messageId;

    private String inReplyTo;

    /** References 头原文（空格分隔的 Message-ID 列表）。 */
    private String referencesHeader;

    /** INBOUND / OUTBOUND（收件箱只写 INBOUND）。 */
    private String direction;

    /** REPLY / AUTO_REPLY / BOUNCE：只有 REPLY 计入回复统计。 */
    private String kind;

    /** MATCHED / MANUAL / UNMATCHED。 */
    private String association;

    /** 关联依据：message-id / references / ambiguous / none / manual。 */
    private String matchedBy;

    private Long matchedSendJobId;

    private String fromName;

    private String fromEmail;

    private String toEmail;

    private String subject;

    /** 正文纯文本（截断后入库）。 */
    private String body;

    /** 正文前 512 字符的单行预览。 */
    private String preview;

    private Long companyId;

    private Long contactId;

    /** UNHANDLED / HANDLED / IGNORED（V11 既有列）。 */
    private String status;

    private OffsetDateTime receivedAt;

    private OffsetDateTime readAt;

    private OffsetDateTime handledAt;

    private String handledNote;

    /** 该消息是否形成了持久抑制（退订/退信）。 */
    private Boolean suppressed;

    private String suppressedReason;

    private Long rfqId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public Long getUid() {
        return uid;
    }

    public void setUid(Long uid) {
        this.uid = uid;
    }

    public Long getUidValidity() {
        return uidValidity;
    }

    public void setUidValidity(Long uidValidity) {
        this.uidValidity = uidValidity;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getInReplyTo() {
        return inReplyTo;
    }

    public void setInReplyTo(String inReplyTo) {
        this.inReplyTo = inReplyTo;
    }

    public String getReferencesHeader() {
        return referencesHeader;
    }

    public void setReferencesHeader(String referencesHeader) {
        this.referencesHeader = referencesHeader;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getAssociation() {
        return association;
    }

    public void setAssociation(String association) {
        this.association = association;
    }

    public String getMatchedBy() {
        return matchedBy;
    }

    public void setMatchedBy(String matchedBy) {
        this.matchedBy = matchedBy;
    }

    public Long getMatchedSendJobId() {
        return matchedSendJobId;
    }

    public void setMatchedSendJobId(Long matchedSendJobId) {
        this.matchedSendJobId = matchedSendJobId;
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName;
    }

    public String getFromEmail() {
        return fromEmail;
    }

    public void setFromEmail(String fromEmail) {
        this.fromEmail = fromEmail;
    }

    public String getToEmail() {
        return toEmail;
    }

    public void setToEmail(String toEmail) {
        this.toEmail = toEmail;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public String getPreview() {
        return preview;
    }

    public void setPreview(String preview) {
        this.preview = preview;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public Long getContactId() {
        return contactId;
    }

    public void setContactId(Long contactId) {
        this.contactId = contactId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public OffsetDateTime getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(OffsetDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }

    public OffsetDateTime getReadAt() {
        return readAt;
    }

    public void setReadAt(OffsetDateTime readAt) {
        this.readAt = readAt;
    }

    public OffsetDateTime getHandledAt() {
        return handledAt;
    }

    public void setHandledAt(OffsetDateTime handledAt) {
        this.handledAt = handledAt;
    }

    public String getHandledNote() {
        return handledNote;
    }

    public void setHandledNote(String handledNote) {
        this.handledNote = handledNote;
    }

    public Boolean getSuppressed() {
        return suppressed;
    }

    public void setSuppressed(Boolean suppressed) {
        this.suppressed = suppressed;
    }

    public String getSuppressedReason() {
        return suppressedReason;
    }

    public void setSuppressedReason(String suppressedReason) {
        this.suppressedReason = suppressedReason;
    }

    public Long getRfqId() {
        return rfqId;
    }

    public void setRfqId(Long rfqId) {
        this.rfqId = rfqId;
    }
}
