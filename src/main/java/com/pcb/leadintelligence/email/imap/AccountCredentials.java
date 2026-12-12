package com.pcb.leadintelligence.email.imap;

/**
 * IMAP 连接参数（迁移 V11 的 {@code email_accounts} 非密字段 + credential_vault 解密的明文口令）。
 *
 * <p>口令只在本对象的生命周期内存在，不写日志、不入库、不回显。
 */
public record AccountCredentials(String host, int port, String security, String username,
                                 String password) {
}
