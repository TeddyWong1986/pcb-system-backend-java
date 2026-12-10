package com.pcb.leadintelligence.email.smtp;

/**
 * SMTP 发信结果三分法（BACKEND-DEPLOYMENT.md「SMTP 结果三分法」）。
 *
 * <ul>
 *   <li>{@link Outcome#ACCEPTED}：服务器明确接受——记录 Message-ID/接受事实，作业终态 ACCEPTED；</li>
 *   <li>{@link Outcome#FAILED}：明确失败（拒绝/认证失败/连接被拒）——记原因，
 *       暂时失败可安全重试，认证失败等永久失败不自动重发；</li>
 *   <li>{@link Outcome#UNKNOWN}：超时或结果未知——保持 UNKNOWN 停止盲目重发，
 *       保留 Message-ID 供人工核对（BACKEND-DEPLOYMENT.md「结果未知」）。</li>
 * </ul>
 *
 * @param serverMessageId 服务器确认/我们提交的 Message-ID（ACCEPTED 时必填）
 * @param error           失败/未知原因（FAILED/UNKNOWN 时必填）
 */
public record SmtpSendResult(Outcome outcome, String serverMessageId, String error) {

    public enum Outcome {
        ACCEPTED, FAILED, UNKNOWN
    }

    public static SmtpSendResult accepted(String serverMessageId) {
        return new SmtpSendResult(Outcome.ACCEPTED, serverMessageId, null);
    }

    public static SmtpSendResult failed(String error) {
        return new SmtpSendResult(Outcome.FAILED, null, error);
    }

    public static SmtpSendResult unknown(String error) {
        return new SmtpSendResult(Outcome.UNKNOWN, null, error);
    }
}
