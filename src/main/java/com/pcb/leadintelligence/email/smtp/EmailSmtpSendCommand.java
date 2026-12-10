package com.pcb.leadintelligence.email.smtp;

/**
 * SMTP 发信命令（稳定 Message-ID 由受理侧生成并透传，重试复用同一 ID）。
 *
 * <p>连接参数来自**账号自身配置**（J13 的 {@code email_accounts.smtp_host/port/security}）：
 * 每个账号可能连不同的服务商，全局 {@code app.email.smtp.*} 只作为缺省兜底。
 * 传入 {@code null} 表示「用全局配置」，不是「不加密」。
 *
 * @param ownerId           作业所有者（vault 取密码）
 * @param accountEmail      发件账号
 * @param accountPassword   已从保险库解出的账号密码（传输层内存使用，不落库）
 * @param toEmail           收件人
 * @param subject           主题
 * @param body              正文
 * @param messageId         稳定 Message-ID（跨重试不变，审计与人工核对用）
 * @param replyToMessageId  回复链锚点（回复该邮件的 Message-ID，可为 null）
 * @param smtpHost          账号 SMTP 主机（null = 用全局配置）
 * @param smtpPort          账号 SMTP 端口（null = 用全局配置）
 * @param smtpSecurity      账号加密方式 {@code SSL/TLS} | {@code STARTTLS}（null = 用全局配置）
 */
public record EmailSmtpSendCommand(long ownerId,
                                   String accountEmail,
                                   String accountPassword,
                                   String toEmail,
                                   String subject,
                                   String body,
                                   String messageId,
                                   String replyToMessageId,
                                   String smtpHost,
                                   Integer smtpPort,
                                   String smtpSecurity) {

    /** 兼容旧调用：不指定账号连接参数，全部走全局配置。 */
    public EmailSmtpSendCommand(long ownerId, String accountEmail, String accountPassword,
                                String toEmail, String subject, String body,
                                String messageId, String replyToMessageId) {
        this(ownerId, accountEmail, accountPassword, toEmail, subject, body,
                messageId, replyToMessageId, null, null, null);
    }
}
