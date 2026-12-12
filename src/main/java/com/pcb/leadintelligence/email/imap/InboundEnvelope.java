package com.pcb.leadintelligence.email.imap;

import java.time.OffsetDateTime;

/**
 * 一封入站邮件的传输层信封（IMAP 拉取结果，未落库）。
 *
 * <p>只承载分类与匹配所需的头字段和纯文本正文；附件与 HTML 正文不解析（收件箱只需要
 * 可读摘要）。{@code finalRecipient} 来自 DSN（message/delivery-status）的 Final-Recipient，
 * 退信抑制优先用它，取不到才回落到发件地址。
 */
public record InboundEnvelope(long uid, String messageId, String fromEmail, String fromName,
                              String toEmail, String subject, String body, String inReplyTo,
                              String references, String autoSubmitted, String contentType,
                              OffsetDateTime receivedAt, boolean nullSender,
                              String listUnsubscribe, String finalRecipient) {
}
