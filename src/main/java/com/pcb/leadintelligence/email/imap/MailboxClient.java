package com.pcb.leadintelligence.email.imap;

import java.util.List;

/**
 * IMAP 收件传输接口（J14）。
 *
 * <p>抽象出接口是为了让同步逻辑（分类/去重/关联/抑制/计数）可以用固定消息夹具做集成测试，
 * 不依赖真实邮箱；生产实现见 {@link JakartaMailboxClient}。
 *
 * <p>约束：单次拉取最多 200 封（时间与内存有界），只读打开文件夹，绝不写入/移动/标记邮箱。
 */
public interface MailboxClient {

    /**
     * 读取文件夹的 UIDVALIDITY。
     *
     * @param credentials 账号连接参数（含解密后的口令）
     * @param folder      文件夹名（收件箱固定 INBOX）
     */
    long getUidValidity(AccountCredentials credentials, String folder);

    /**
     * 拉取 UID 大于 {@code lastUid} 的消息（升序，最多 200 封）。
     *
     * @param credentials 账号连接参数
     * @param folder      文件夹名
     * @param lastUid     上次处理到的最大 UID（0 表示从头读取）
     */
    List<InboundEnvelope> fetchSince(AccountCredentials credentials, String folder, long lastUid);
}
