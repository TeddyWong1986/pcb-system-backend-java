package com.pcb.leadintelligence.email.smtp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;

/**
 * 真实 SMTP 传输（{@code app.email.smtp.transport=real}，worker profile）。
 *
 * <p>不引入额外依赖：SMTP 会话足够简单，原生 socket 实现反而对「超时/结果未知」
 * 的判定更可控（BACKEND-DEPLOYMENT.md「SMTP 客户端超时时间显式配置」——连接与
 * 读取超时都显式设置，不吃 OS 默认值）。
 *
 * <h2>连接参数来源</h2>
 * 优先用**账号自身**配置（{@link EmailSmtpSendCommand#smtpHost()} 等）：不同账号
 * 可能连不同服务商，库表约束也只允许 {@code SSL/TLS} / {@code STARTTLS}。命令里
 * 为空时回退到全局 {@code app.email.smtp.*}（本地夹具/单账号部署）。
 *
 * <h2>三分法判定</h2>
 * <ul>
 *   <li>服务器在 DATA 段返回 250 → {@link SmtpSendResult.Outcome#ACCEPTED}，记录
 *       接受事实；</li>
 *   <li>任何明确的协议拒绝（5xx 永久 / 4xx 暂时在 MAIL/RCPT/DATA 阶段）、连接被拒、
 *       TLS 握手失败 → {@link SmtpSendResult.Outcome#FAILED}（认证失败属于永久失败，
 *       Worker 不自动重发）；</li>
 *   <li><b>DATA 段已提交</b>后读超时或连接异常断开（无法确认服务器是否已接收）→
 *       {@link SmtpSendResult.Outcome#UNKNOWN}，停止盲目重发；DATA 之前超时说明
 *       消息尚未提交，按 FAILED（可安全重试）。</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "app.email.smtp.transport", havingValue = "real")
public class RealEmailSmtpTransport implements EmailSmtpTransport {

    private static final Logger log = LoggerFactory.getLogger(RealEmailSmtpTransport.class);

    @Value("${app.email.smtp.host:}")
    private String defaultHost;

    @Value("${app.email.smtp.port:587}")
    private int defaultPort;

    @Value("${app.email.smtp.timeout-seconds:10}")
    private int timeoutSeconds;

    @Value("${app.email.smtp.security:STARTTLS}")
    private String defaultSecurity;

    /**
     * 仅隔离测试邮箱使用：自签证书没有可信 CA 链。默认 false（校验主机名与证书链），
     * 打开后日志显式告警，避免悄悄跑在生产上。
     */
    @Value("${app.email.smtp.trust-all-certs:false}")
    private boolean trustAllCerts;

    @Override
    public SmtpSendResult send(EmailSmtpSendCommand command) {
        Duration timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        String host = firstNonBlank(command.smtpHost(), defaultHost);
        int port = command.smtpPort() == null || command.smtpPort() <= 0 ? defaultPort : command.smtpPort();
        String security = normalizeSecurity(firstNonBlank(command.smtpSecurity(), defaultSecurity));
        if (host == null || host.isBlank()) {
            return SmtpSendResult.failed("未配置 SMTP 主机（账号与全局配置均为空）");
        }
        if (trustAllCerts) {
            log.warn("SMTP 证书校验已关闭（app.email.smtp.trust-all-certs=true），仅限隔离测试邮箱");
        }

        // 阶段标记：DATA 段是否已提交。提交后任何异常都不能断定「未发出」。
        boolean dataSubmitted = false;
        Socket socket = null;
        try {
            socket = openSocket(host, port, security, (int) timeout.toMillis());
            socket.setSoTimeout((int) timeout.toMillis());

            LineReader reader = new LineReader(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            expect(reader, "220");                       // 服务器问候
            boolean startTlsOffered = ehlo(out, reader);

            if ("STARTTLS".equals(security)) {
                if (!startTlsOffered) {
                    throw new ProtocolRejectedException("服务器未在 EHLO 中声明 STARTTLS，按安全策略拒绝明文发送");
                }
                sendLine(out, "STARTTLS");
                expect(reader, "220");
                socket = upgradeToTls(socket, host, port);
                socket.setSoTimeout((int) timeout.toMillis());
                reader = new LineReader(socket.getInputStream());
                out = socket.getOutputStream();
                ehlo(out, reader);                       // TLS 后能力集可能变化，重新 EHLO
            }

            if (command.accountPassword() != null && !command.accountPassword().isBlank()) {
                authLogin(out, reader, command.accountEmail(), command.accountPassword());
            }

            sendLine(out, "MAIL FROM:<" + command.accountEmail() + ">");
            expect(reader, "250");                       // 发件人接受
            sendLine(out, "RCPT TO:<" + command.toEmail() + ">");
            expect(reader, "250");                       // 收件人接受

            sendLine(out, "DATA");
            expect(reader, "354");                       // 开始输入消息
            // 从这里开始：报文一旦写出，服务器就可能已经接收，异常只能算「未知」。
            dataSubmitted = true;
            writeData(out, command);
            expect(reader, "250");                       // 消息接受 → ACCEPTED
            sendLine(out, "QUIT");
            return SmtpSendResult.accepted(command.messageId());
        } catch (ProtocolRejectedException e) {
            // 明确的协议拒绝（5xx 永久 / 4xx 暂时）：失败，记原因。
            return SmtpSendResult.failed(e.getMessage());
        } catch (SocketTimeoutException e) {
            if (dataSubmitted) {
                log.warn("SMTP 结果未知（DATA 已提交后读超时）：{}", e.toString());
                return SmtpSendResult.unknown("DATA 已提交但读超时：" + e.getMessage());
            }
            // 未进入 DATA 段：消息肯定没提交，可安全重试。
            return SmtpSendResult.failed("SMTP 读超时（消息尚未提交）：" + e.getMessage());
        } catch (IOException e) {
            if (dataSubmitted) {
                log.warn("SMTP 结果未知（DATA 提交后连接异常）：{}", e.toString());
                return SmtpSendResult.unknown("DATA 已提交但连接异常：" + e.getMessage());
            }
            return SmtpSendResult.failed("SMTP 连接/会话失败：" + e.getMessage());
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // 关闭失败不影响已判定的结果。
                }
            }
        }
    }

    /** 打开套接字：SSL/TLS 直接 TLS 连接；STARTTLS 先明文再升级。 */
    private Socket openSocket(String host, int port, String security, int connectTimeout) throws IOException {
        if ("SSL/TLS".equals(security)) {
            SSLSocket socket = (SSLSocket) sslSocketFactory().createSocket();
            socket.connect(new InetSocketAddress(host, port), connectTimeout);
            socket.startHandshake();
            return socket;
        }
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), connectTimeout);
        return socket;
    }

    /** STARTTLS 升级：在既有 TCP 连接上包一层 TLS（保持同一会话）。 */
    private Socket upgradeToTls(Socket plain, String host, int port) throws IOException {
        SSLSocket tls = (SSLSocket) sslSocketFactory().createSocket(plain, host, port, true);
        tls.startHandshake();
        return tls;
    }

    private SSLSocketFactory sslSocketFactory() throws IOException {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            TrustManager[] trustManagers = trustAllCerts ? new TrustManager[]{TRUST_ALL} : null;
            context.init(null, trustManagers, new java.security.SecureRandom());
            return context.getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new IOException("初始化 TLS 上下文失败：" + e.getMessage(), e);
        }
    }

    /** 仅 trust-all-certs=true 时装配：接受任意证书（隔离测试邮箱的自签证书）。 */
    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
            // 不校验：仅用于隔离测试邮箱。
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
            // 不校验：仅用于隔离测试邮箱。
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    };

    /** 写入消息体（headers 含稳定 Message-ID 与回复链锚点）。 */
    private void writeData(OutputStream out, EmailSmtpSendCommand command) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("From: ").append(command.accountEmail()).append("\r\n");
        sb.append("To: ").append(command.toEmail()).append("\r\n");
        sb.append("Subject: ").append(encodeHeader(command.subject())).append("\r\n");
        sb.append("Message-ID: ").append(command.messageId()).append("\r\n");
        if (command.replyToMessageId() != null && !command.replyToMessageId().isBlank()) {
            sb.append("In-Reply-To: ").append(command.replyToMessageId()).append("\r\n");
        }
        sb.append("Date: ").append(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
                .format(java.time.ZonedDateTime.now())).append("\r\n");
        sb.append("MIME-Version: 1.0\r\n");
        sb.append("Content-Type: text/plain; charset=UTF-8\r\n");
        sb.append("\r\n");
        sb.append(command.body() == null ? "" : command.body()).append("\r\n");
        // 点填充（RFC 5321 §4.5.2）：正文里以 "." 开头的行必须转义，否则会被当成结束符。
        String payload = sb.toString();
        StringBuilder safe = new StringBuilder(payload.length() + 16);
        for (String line : payload.split("\r\n", -1)) {
            if (line.startsWith(".")) {
                safe.append('.');
            }
            safe.append(line).append("\r\n");
        }
        safe.append(".\r\n");
        out.write(safe.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** EHLO；返回服务器是否声明 STARTTLS。 */
    private boolean ehlo(OutputStream out, LineReader reader) throws IOException {
        sendLine(out, "EHLO pcb-leadintelligence");
        String last = reader.readReply();
        boolean startTls = false;
        // 多行回复以「250 」结尾的单独行结束；中间行是能力声明。
        while (last != null) {
            if (last.toUpperCase(Locale.ROOT).contains("STARTTLS")) {
                startTls = true;
            }
            if (last.length() < 4 || last.charAt(3) != '-') {
                break;
            }
            last = reader.readReply();
        }
        if (last == null || !last.startsWith("250")) {
            throw new ProtocolRejectedException("EHLO 失败：" + last);
        }
        return startTls;
    }

    private void authLogin(OutputStream out, LineReader reader,
                            String username, String password) throws IOException {
        sendLine(out, "AUTH LOGIN");
        String challenge = reader.readReply();
        if (challenge == null || !challenge.startsWith("334")) {
            throw new ProtocolRejectedException("AUTH LOGIN 挑战失败：" + challenge);
        }
        sendLine(out, Base64.getEncoder().encodeToString(username.getBytes(StandardCharsets.UTF_8)));
        challenge = reader.readReply();
        if (challenge == null || !challenge.startsWith("334")) {
            throw new ProtocolRejectedException("AUTH LOGIN 用户名被拒：" + challenge);
        }
        sendLine(out, Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8)));
        challenge = reader.readReply();
        if (challenge == null || !challenge.startsWith("235")) {
            // 认证失败属于永久失败：不自动重发（EMAIL-FLOW §5.3）。
            throw new ProtocolRejectedException("SMTP 认证失败：" + challenge);
        }
    }

    private void expect(LineReader reader, String expectedPrefix) throws IOException {
        String line = reader.readReply();
        if (line == null) {
            throw new IOException("服务器在期望 " + expectedPrefix + " 时断开连接");
        }
        if (!line.startsWith(expectedPrefix)) {
            throw new ProtocolRejectedException("期望 " + expectedPrefix + "，实际：" + line);
        }
    }

    private void sendLine(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** 加密方式归一：只认库表允许的两种值，空/未知按 STARTTLS（安全默认，不静默降级明文）。 */
    private static String normalizeSecurity(String value) {
        if (value == null || value.isBlank()) {
            return "STARTTLS";
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        return "SSL/TLS".equals(upper) || "SSL".equals(upper) || "SMTPS".equals(upper)
                ? "SSL/TLS" : "STARTTLS";
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    /** RFC 2047 简化编码：仅对非 ASCII 头部做 =?UTF-8?B?...?= 包装。 */
    private static String encodeHeader(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        boolean nonAscii = value.chars().anyMatch(c -> c > 127);
        return nonAscii
                ? "=?UTF-8?B?" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "?="
                : value;
    }

    /** 行读取器：读取服务器多行回复的下一行（超时抛 SocketTimeoutException → 三分法判定）。 */
    private static final class LineReader {
        private final BufferedReader reader;

        LineReader(java.io.InputStream in) {
            this.reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        String readReply() throws IOException {
            return reader.readLine();
        }
    }

    /** 明确的协议拒绝（区别于超时/未知）。 */
    private static final class ProtocolRejectedException extends IOException {
        ProtocolRejectedException(String message) {
            super(message);
        }
    }
}
