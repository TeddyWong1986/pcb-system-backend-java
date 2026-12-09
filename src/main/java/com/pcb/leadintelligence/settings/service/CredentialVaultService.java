package com.pcb.leadintelligence.settings.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.settings.domain.CredentialEntry;
import com.pcb.leadintelligence.settings.mapper.CredentialVaultMapper;
import com.pcb.leadintelligence.settings.security.CredentialCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 凭据库服务（SECURITY.md「凭据加密存储」「轮换」）。
 *
 * <p>三条铁律：
 * <ol>
 *   <li>明文只在 {@link #store} 的参数里出现，写库前立刻加密；任何读取路径都不返回明文。</li>
 *   <li>脱敏提示 {@code ••••1234} 由密文对应的明文生成，响应/日志/导出只允许它。</li>
 *   <li>解密失败不静默降级：调用方拿到异常，按「安全拒绝执行」处理并告警（SECURITY.md）。</li>
 * </ol>
 *
 * <p>轮换 = 同一 reference_key 覆盖密文并 key_version+1；旧密文不保留（密钥材料不留存，
 * 轮换完成后旧版本即不可解密——这是刻意的安全取舍，审计只记版本号）。
 */
@Service
public class CredentialVaultService {

    private static final Logger log = LoggerFactory.getLogger(CredentialVaultService.class);

    public static final String SCOPE_AI = "ai";
    public static final String REFERENCE_API_KEY = "api-key";

    private final CredentialVaultMapper vaultMapper;
    private final CredentialCipher cipher;

    public CredentialVaultService(CredentialVaultMapper vaultMapper, CredentialCipher cipher) {
        this.vaultMapper = vaultMapper;
        this.cipher = cipher;
    }

    /**
     * 写入或轮换凭据。空明文 = 调用方未携带（写-only 语义），此时**不动**已存凭据——
     * GET /settings 的 apiKeyHint 保持原值，删除凭据走后续任务的能力开关。
     */
    public void store(Long ownerId, String scope, String referenceKey, String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return;
        }
        CredentialEntry existing = vaultMapper.find(ownerId, scope, referenceKey);
        int keyVersion = existing == null || existing.getKeyVersion() == null ? 1 : existing.getKeyVersion() + 1;
        CredentialEntry entry = new CredentialEntry();
        entry.setId(IdWorker.getId());
        entry.setOwnerId(ownerId);
        entry.setScope(scope);
        entry.setReferenceKey(referenceKey);
        entry.setCiphertext(cipher.encrypt(plaintext));
        entry.setKeyVersion(keyVersion);
        entry.setMaskedHint(CredentialCipher.maskedHint(plaintext));
        vaultMapper.saveOrUpdate(entry);
        log.info("凭据已加密保存 ownerId={} scope={} referenceKey={} keyVersion={}（仅记录版本，无明文）",
                ownerId, scope, referenceKey, keyVersion);
    }

    /** 读取脱敏提示；无凭据返回 null（UI 显示「未配置」而不是空串）。 */
    public String maskedHint(Long ownerId, String scope, String referenceKey) {
        CredentialEntry entry = vaultMapper.find(ownerId, scope, referenceKey);
        return entry == null ? null : entry.getMaskedHint();
    }

    /** 是否已配置凭据（能力状态判定用）。 */
    public boolean isConfigured(Long ownerId, String scope, String referenceKey) {
        return vaultMapper.find(ownerId, scope, referenceKey) != null;
    }

    /** 当前密钥版本（审计用；未配置返回 0）。 */
    public int currentKeyVersion(Long ownerId, String scope, String referenceKey) {
        CredentialEntry entry = vaultMapper.find(ownerId, scope, referenceKey);
        return entry == null || entry.getKeyVersion() == null ? 0 : entry.getKeyVersion();
    }

    /**
     * 解密给被授权模块使用（AI 调用、SMTP 试连等）。解密失败抛异常，调用方拒绝执行并告警。
     */
    public String reveal(Long ownerId, String scope, String referenceKey) {
        CredentialEntry entry = vaultMapper.find(ownerId, scope, referenceKey);
        if (entry == null) {
            return null;
        }
        return cipher.decrypt(entry.getCiphertext());
    }
}
