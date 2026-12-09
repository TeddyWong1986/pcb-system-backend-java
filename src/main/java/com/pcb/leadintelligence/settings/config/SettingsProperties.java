package com.pcb.leadintelligence.settings.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 设置与凭据配置（前缀 {@code app.settings}）。
 *
 * <p>主密钥**必须与密文分开保存**（SECURITY.md）：它只从环境变量/外部密钥管理读取，
 * 不进版本库、不写进日志。默认值仅用于本地与测试，生产 profile 必须覆盖。
 */
@ConfigurationProperties(prefix = "app.settings")
public class SettingsProperties {

    /**
     * 凭据加密主密钥（32 字节，Base64 或原文）。
     *
     * <p>本地/测试默认值是固定的测试密钥——它公开在代码里，**不承载任何真实秘密**；
     * 生产环境通过 {@code SETTINGS_CREDENTIAL_KEY} 环境变量注入，缺失时服务照常启动，
     * 但已加密的凭据将无法解密（解密失败按 SECURITY.md 安全拒绝执行并告警）。
     */
    private String credentialKey = "pcb-local-test-credential-key-do-not-use-in-prod";

    /** 导出分批读取的行数：流式写 CSV，每批独立查询，内存与总行数无关。 */
    private int exportBatchSize = 500;

    public String getCredentialKey() {
        return credentialKey;
    }

    public void setCredentialKey(String credentialKey) {
        this.credentialKey = credentialKey;
    }

    public int getExportBatchSize() {
        return exportBatchSize;
    }

    public void setExportBatchSize(int exportBatchSize) {
        this.exportBatchSize = exportBatchSize;
    }
}
