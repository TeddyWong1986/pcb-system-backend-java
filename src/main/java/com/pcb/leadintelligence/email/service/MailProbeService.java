package com.pcb.leadintelligence.email.service;

import com.pcb.leadintelligence.email.domain.EmailAccount;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Properties;

/**
 * SMTP/IMAP 真实协议试连（J13，Q-17：连接、认证与 TLS 错误分别可诊断）。
 *
 * <p>用 Jakarta Mail（angus-mail）真实发起连接：SMTP 走 {@code Transport.connect}，
 * IMAP 走 {@code Store.connect}，口令来自 credential_vault（解密失败按安全拒绝执行，
 * 抛出后由账号服务转为 TLS/认证之外的明确错误）。不发送任何邮件、不写入邮箱。
 *
 * <p>失败分类：
 * <ul>
 *   <li>{@code AUTH_FAILED}：服务器拒绝认证（535、Username and Password not accepted…）；</li>
 *   <li>{@code TLS_ERROR}：TLS/SSL 握手或证书问题；</li>
 *   <li>{@code FAILED}：其余连接失败（网络不可达、端口拒连、超时）。</li>
 * </ul>
 *
 * <p>连接超时固定 10 秒，避免测试请求长时间挂起；状态与原始错误信息一并返回，
 * Chrome 端按 protocol 分别展示（Q-17）。
 */
@Service
public class MailProbeService {

    private static final Logger log = LoggerFactory.getLogger(MailProbeService.class);

    /** 试连超时（毫秒）。 */
    private static final int TIMEOUT_MS = 10_000;

    /**
     * 仅隔离测试邮箱使用：自签证书没有可信 CA 链，Jakarta Mail 会按 TLS_ERROR 拒绝。
     * 默认 false；与 {@code app.email.smtp.trust-all-certs} 同一个开关，试连与真实发信
     * 必须对证书策略保持一致，否则会出现「试连通过但发信失败」的假绿灯。
     */
    @org.springframework.beans.factory.annotation.Value("${app.email.smtp.trust-all-certs:false}")
    private boolean trustAllCerts;

    /** 探测结果：status 四态之一 + 原始错误信息（截断到 512 字符入库）。 */
    public record ProbeResult(String status, String message) {
    }

    /**
     * SMTP 试连：真实连接 + 认证（不发送邮件）。
     *
     * @param account  账号配置（host/port/security/username）
     * @param password 解密后的 SMTP 口令（明文只在本方法参数中出现）
     */
    public ProbeResult probeSmtp(EmailAccount account, String password) {
        if (account.getSmtpHost() == null || account.getSmtpHost().isBlank()) {
            return new ProbeResult("FAILED", "未配置 SMTP 主机");
        }
        Properties props = new Properties();
        props.put("mail.smtp.host", account.getSmtpHost());
        props.put("mail.smtp.port", String.valueOf(account.getSmtpPort()));
        props.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MS));
        props.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MS));
        if ("SSL/TLS".equals(account.getSmtpSecurity())) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
            // 服务器未声明 STARTTLS 时直接失败，不静默降级为明文（与发信传输的安全默认一致）。
            props.put("mail.smtp.starttls.required", "true");
        }
        if (trustAllCerts) {
            // 与发信传输共用开关：自签证书的隔离测试邮箱要能试连成功，
            // 否则出现「试连 TLS_ERROR、真实发信却通过」的反向假信号。
            props.put("mail.smtp.ssl.trust", "*");
            props.put("mail.smtp.ssl.checkserveridentity", "false");
        }
        Session session = Session.getInstance(props);
        try {
            // Transport.connect 完成 TCP + TLS（按需）+ AUTH；不发送任何消息。
            try (Transport transport = session.getTransport("smtp")) {
                transport.connect(account.getSmtpHost(), account.getSmtpPort(),
                        account.getSmtpUsername(), password);
            }
            return new ProbeResult("CONNECTED", "SMTP 连接与认证成功");
        } catch (MessagingException ex) {
            return classify("SMTP", ex);
        } catch (Exception ex) {
            // 非 MessagingException 的运行时异常（网络层）也按连接失败归类。
            return new ProbeResult("FAILED", truncate("SMTP 连接失败: " + ex.getMessage()));
        }
    }

    /**
     * IMAP 试连：真实连接 + 认证并打开 INBOX 试探（不拉取正文）。
     *
     * @param account  账号配置
     * @param password 解密后的 IMAP 口令
     */
    public ProbeResult probeImap(EmailAccount account, String password) {
        if (account.getImapHost() == null || account.getImapHost().isBlank()) {
            return new ProbeResult("FAILED", "未配置 IMAP 主机");
        }
        Properties props = new Properties();
        props.put("mail.imap.host", account.getImapHost());
        props.put("mail.imap.port", String.valueOf(account.getImapPort()));
        props.put("mail.imap.connectiontimeout", String.valueOf(TIMEOUT_MS));
        props.put("mail.imap.timeout", String.valueOf(TIMEOUT_MS));
        if ("SSL/TLS".equals(account.getImapSecurity())) {
            props.put("mail.imap.ssl.enable", "true");
        } else {
            props.put("mail.imap.starttls.enable", "true");
            props.put("mail.imap.starttls.required", "true");
        }
        if (trustAllCerts) {
            props.put("mail.imap.ssl.trust", "*");
            props.put("mail.imap.ssl.checkserveridentity", "false");
        }
        Session session = Session.getInstance(props);
        try (Store store = session.getStore("imap")) {
            store.connect(account.getImapHost(), account.getImapPort(),
                    account.getImapUsername(), password);
            // 打开 INBOX 试探文件夹可读性；失败同样按协议错误归类。
            store.getFolder("INBOX").open(jakarta.mail.Folder.READ_ONLY);
            return new ProbeResult("CONNECTED", "IMAP 连接、认证与 INBOX 读取成功");
        } catch (MessagingException ex) {
            return classify("IMAP", ex);
        } catch (Exception ex) {
            return new ProbeResult("FAILED", truncate("IMAP 连接失败: " + ex.getMessage()));
        }
    }

    /** 按异常信息分类：认证 → AUTH_FAILED；TLS/证书 → TLS_ERROR；其余 → FAILED。 */
    private ProbeResult classify(String protocol, MessagingException ex) {
        String text = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase();
        if (text.contains("authentication") || text.contains("535") || text.contains("username and password")
                || text.contains("login denied") || text.contains("auth") || text.contains("535 ")) {
            return new ProbeResult("AUTH_FAILED", truncate(protocol + " 认证被拒绝: " + ex.getMessage()));
        }
        if (text.contains("tls") || text.contains("ssl") || text.contains("handshake")
                || text.contains("certificate") || text.contains("pkix") || text.contains("unrecognized ssl message")
                || text.contains("protocol") || text.contains("end of file")) {
            return new ProbeResult("TLS_ERROR", truncate(protocol + " TLS/SSL 错误: " + ex.getMessage()));
        }
        return new ProbeResult("FAILED", truncate(protocol + " 连接失败: " + ex.getMessage()));
    }

    /** 截断到 512 字符，与 email_accounts.smtp_message/imap_message 列宽一致。 */
    private String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() > 512 ? message.substring(0, 512) : message;
    }

    /** 校验发件地址格式（互联网地址解析），供账号保存前使用。 */
    public void requireValidAddress(String emailAddress) {
        try {
            InternetAddress.parse(emailAddress, true);
        } catch (Exception ex) {
            throw new com.pcb.leadintelligence.platform.error.BusinessException(
                    com.pcb.leadintelligence.platform.error.ErrorKey.VALIDATION_FAILED,
                    "发件地址不是有效的互联网地址: " + emailAddress,
                    com.pcb.leadintelligence.platform.web.ErrorDetails.of(
                            "VALIDATION_FAILED",
                            java.util.List.of(new com.pcb.leadintelligence.platform.error.FieldErrorItem(
                                    "emailAddress", "VALIDATION_FAILED", ex.getMessage()))));
        }
    }
}
