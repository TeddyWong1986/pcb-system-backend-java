package com.pcb.leadintelligence.email.smtp;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 桩 SMTP 传输（{@code app.email.smtp.transport=stub}，默认）。
 *
 * <p>本地与集成测试运行真实 Worker 流程（抢占、双重校验、三分法、回写）而不触网：
 * 合成接受结果，{@code serverMessageId} 记录为桩服务器确认（便于断言接受事实落库）。
 * 生产 worker profile 必须显式配置 {@code real}。
 */
@Component
@ConditionalOnProperty(name = "app.email.smtp.transport", havingValue = "stub", matchIfMissing = true)
public class StubEmailSmtpTransport implements EmailSmtpTransport {

    /** 测试覆盖钩子：置位后桩返回该结果（集成测试模拟 FAILED/UNKNOWN 三分法）。 */
    private static volatile SmtpSendResult override;

    public static void overrideWith(SmtpSendResult result) {
        override = result;
    }

    public static void clearOverride() {
        override = null;
    }

    @Override
    public SmtpSendResult send(EmailSmtpSendCommand command) {
        if (override != null) {
            return override;
        }
        // 桩服务器确认：接受事实与稳定 Message-ID 一并返回（smtp_message_id 列）。
        return SmtpSendResult.accepted("<stub-" + command.messageId() + "@pcb-test.invalid>");
    }
}
