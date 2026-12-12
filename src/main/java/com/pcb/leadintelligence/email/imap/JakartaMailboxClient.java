package com.pcb.leadintelligence.email.imap;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Jakarta Mail 实现的 IMAP 收件传输（J14）。
 *
 * <p>只读边界：{@code Folder.READ_ONLY} 打开，拉完即关闭，绝不写入/移动/标记邮箱，
 * 因此「同步」对用户邮箱没有任何副作用，重复执行只有幂等写入本地库。
 *
 * <p>时间与资源有界：连接超时 10s、读超时 20s、单次最多 200 封、正文最多 20000 字符、
 * MIME 递归深度最多 4 层。未配置 IMAP 主机直接抛 {@code SERVICE_UNAVAILABLE}，
 * 让调用方把「账号没配好」与「网络/认证失败」区分开。
 */
@Component
public class JakartaMailboxClient implements MailboxClient {

    private static final Logger log = LoggerFactory.getLogger(JakartaMailboxClient.class);

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int MAX_MESSAGES = 200;
    private static final int MAX_DEPTH = 4;
    private static final int MAX_BODY_CHARS = 20_000;

    /** 与试连/发信共用证书策略开关，避免「试连通过、收件失败」的假绿灯。 */
    @Value("${app.email.smtp.trust-all-certs:false}")
    private boolean trustAllCerts;

    @Override
    public long getUidValidity(AccountCredentials credentials, String folderName) {
        Store store = connect(credentials);
        try {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                return ((UIDFolder) folder).getUIDValidity();
            } finally {
                folder.close(false);
            }
        } catch (MessagingException ex) {
            throw failure("读取 IMAP UIDVALIDITY 失败", ex);
        } finally {
            closeQuietly(store);
        }
    }

    @Override
    public List<InboundEnvelope> fetchSince(AccountCredentials credentials, String folderName,
                                            long lastUid) {
        Store store = connect(credentials);
        try {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                UIDFolder uidFolder = (UIDFolder) folder;
                Message[] messages = uidFolder.getMessagesByUID(Math.max(lastUid + 1, 1),
                        UIDFolder.LASTUID);
                List<InboundEnvelope> envelopes = new ArrayList<>();
                for (Message message : messages) {
                    if (envelopes.size() >= MAX_MESSAGES) {
                        log.info("IMAP 单次拉取达到上限 {} 封，剩余消息留待下次同步", MAX_MESSAGES);
                        break;
                    }
                    envelopes.add(toEnvelope(uidFolder, message));
                }
                return envelopes;
            } finally {
                folder.close(false);
            }
        } catch (MessagingException | IOException ex) {
            throw failure("IMAP 收件拉取失败", ex);
        } finally {
            closeQuietly(store);
        }
    }

    // ---------------------------------------------------------------------
    // 内部：连接与消息解析
    // ---------------------------------------------------------------------

    private Store connect(AccountCredentials credentials) {
        if (credentials == null || credentials.host() == null || credentials.host().isBlank()) {
            throw new BusinessException(ErrorKey.SERVICE_UNAVAILABLE,
                    "邮箱账号未配置 IMAP 主机，无法收件同步");
        }
        Properties props = new Properties();
        props.put("mail.imap.host", credentials.host());
        props.put("mail.imap.port", String.valueOf(credentials.port()));
        props.put("mail.imap.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imap.timeout", String.valueOf(READ_TIMEOUT_MS));
        if ("SSL/TLS".equals(credentials.security())) {
            props.put("mail.imap.ssl.enable", "true");
        } else {
            props.put("mail.imap.starttls.enable", "true");
            // 服务器未声明 STARTTLS 时直接失败，不静默降级为明文（与试连口径一致）。
            props.put("mail.imap.starttls.required", "true");
        }
        if (trustAllCerts) {
            props.put("mail.imap.ssl.trust", "*");
            props.put("mail.imap.ssl.checkserveridentity", "false");
        }
        Session session = Session.getInstance(props);
        try {
            Store store = session.getStore("imap");
            store.connect(credentials.host(), credentials.port(), credentials.username(),
                    credentials.password());
            return store;
        } catch (MessagingException ex) {
            throw failure("IMAP 连接或认证失败", ex);
        }
    }

    private InboundEnvelope toEnvelope(UIDFolder uidFolder, Message message)
            throws MessagingException, IOException {
        long uid = uidFolder.getUID(message);
        String fromEmail = null;
        String fromName = null;
        Address[] froms = message.getFrom();
        if (froms != null && froms.length > 0 && froms[0] instanceof InternetAddress address) {
            fromEmail = blankToNull(address.getAddress());
            fromName = blankToNull(address.getPersonal());
        }
        boolean nullSender = fromEmail == null || "<>".equals(header(message, "Return-Path"));
        OffsetDateTime receivedAt = message.getReceivedDate() == null
                ? OffsetDateTime.now()
                : message.getReceivedDate().toInstant().atOffset(java.time.ZoneOffset.UTC);
        return new InboundEnvelope(
                uid,
                blankToNull(header(message, "Message-ID")),
                fromEmail,
                fromName,
                firstRecipient(message),
                blankToNull(message.getSubject()),
                truncate(textOf(message), MAX_BODY_CHARS),
                blankToNull(header(message, "In-Reply-To")),
                blankToNull(header(message, "References")),
                autoSubmittedHeader(message),
                blankToNull(message.getContentType()),
                receivedAt,
                nullSender,
                blankToNull(header(message, "List-Unsubscribe")),
                finalRecipient(message, 0));
    }

    /** Auto-Submitted 头 + X-Autoreply 存在性（老客户端只发后者）。 */
    private String autoSubmittedHeader(Message message) throws MessagingException {
        String autoSubmitted = header(message, "Auto-Submitted");
        String autoReply = header(message, "X-Autoreply");
        if (autoReply != null) {
            return autoSubmitted == null ? "auto-replied" : autoSubmitted + " auto-replied";
        }
        return autoSubmitted;
    }

    private String firstRecipient(Message message) throws MessagingException {
        Address[] to = message.getRecipients(Message.RecipientType.TO);
        if (to != null && to.length > 0 && to[0] instanceof InternetAddress address) {
            return blankToNull(address.getAddress());
        }
        return null;
    }

    /** 纯文本正文；只有 HTML 时做最小标签剥离，保证预览可读。 */
    private String textOf(Part part) throws MessagingException, IOException {
        String text = extractText(part, 0);
        if (text == null || text.isBlank()) {
            text = extractHtml(part, 0);
        }
        return text == null ? "" : text;
    }

    private String extractText(Part part, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH) {
            return "";
        }
        if (part.isMimeType("text/plain")) {
            Object content = part.getContent();
            return content instanceof String text ? text : "";
        }
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < multipart.getCount() && builder.length() < MAX_BODY_CHARS; i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                String text = extractText(bodyPart, depth + 1);
                if (text != null && !text.isBlank()) {
                    if (builder.length() > 0) {
                        builder.append("\n\n");
                    }
                    builder.append(text);
                }
            }
            return builder.toString();
        }
        return "";
    }

    private String extractHtml(Part part, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH) {
            return "";
        }
        if (part.isMimeType("text/html")) {
            Object content = part.getContent();
            return content instanceof String html ? html.replaceAll("<[^>]+>", " ") : "";
        }
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < multipart.getCount() && builder.length() < MAX_BODY_CHARS; i++) {
                String text = extractHtml(multipart.getBodyPart(i), depth + 1);
                if (text != null && !text.isBlank()) {
                    builder.append(text).append(' ');
                }
            }
            return builder.toString();
        }
        return "";
    }

    /** DSN 的 Final-Recipient（退信抑制优先用它，取不到再由调用方回落到发件地址）。 */
    private String finalRecipient(Part part, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH) {
            return null;
        }
        if (part.isMimeType("message/delivery-status")) {
            // angus-mail 没有暴露 DeliveryStatus 类型，直接读该 part 的原始文本解析
            // Final-Recipient 字段（DSN 的固定格式：Final-Recipient: rfc822; user@host）。
            String text = new String(part.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("Final-Recipient:\\s*rfc822\\s*;\\s*(\\S+)",
                            java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(text);
            if (matcher.find()) {
                return matcher.group(1).trim();
            }
            return null;
        }
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                String recipient = finalRecipient(multipart.getBodyPart(i), depth + 1);
                if (recipient != null) {
                    return recipient;
                }
            }
        }
        if (part.isMimeType("message/rfc822")) {
            Object content = part.getContent();
            if (content instanceof Message nested) {
                return finalRecipient(nested, depth + 1);
            }
        }
        return null;
    }

    private String header(Message message, String name) throws MessagingException {
        String[] values = message.getHeader(name);
        if (values == null || values.length == 0 || values[0] == null || values[0].isBlank()) {
            return null;
        }
        return values[0].trim();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private void closeQuietly(Store store) {
        try {
            store.close();
        } catch (MessagingException ex) {
            log.debug("关闭 IMAP Store 失败（已忽略）: {}", ex.getMessage());
        }
    }

    private BusinessException failure(String message, Exception ex) {
        String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        return new BusinessException(ErrorKey.SERVICE_UNAVAILABLE,
                message + ": " + truncate(detail, 400));
    }
}
