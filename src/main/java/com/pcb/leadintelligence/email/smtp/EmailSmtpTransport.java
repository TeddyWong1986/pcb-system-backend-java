package com.pcb.leadintelligence.email.smtp;

/**
 * SMTP 传输层抽象（EMAIL-FLOW §6：真实发送由 J15 Worker 完成）。
 *
 * <p>实现按 {@code app.email.smtp.transport} 装配：
 * <ul>
 *   <li>{@code stub}（默认，api profile）：合成接受结果，供本地与集成测试运行真实
 *       Worker 流程而不触网；</li>
 *   <li>{@code real}（worker profile）：原生 socket 真实 SMTP（SSL/TLS 或 STARTTLS），
 *       按「接受/失败/结果未知」分类。</li>
 * </ul>
 */
public interface EmailSmtpTransport {

    /**
     * 发送一封邮件。稳定 Message-ID 由命令携带（重试复用同一 ID）。
     *
     * <p>实现不得在内部重试——重试编排属于 Worker（退避、上限、审计事件）。
     */
    SmtpSendResult send(EmailSmtpSendCommand command);
}
