package com.pcb.leadintelligence.email.mapper;

/**
 * 禁用邮箱账号时暂停的 QUEUED 作业引用（暂停清单展示行）。
 *
 * @param id     作业 ID
 * @param subject 邮件主题
 * @param toEmail 收件人
 */
public record PausedJobRef(long id, String subject, String toEmail) {
}
