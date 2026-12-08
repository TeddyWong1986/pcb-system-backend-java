package com.pcb.leadintelligence.auth.bootstrap;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.auth.domain.AuthSession;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.auth.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Pattern;

/**
 * Owner 初始化与运维侧重置（D-M1-02 / D-M1-03）。
 *
 * <p>三条硬约束，每条都有对应的失败方式：
 * <ol>
 *   <li><b>密码不来自仓库、不来自命令行参数</b>：只从环境变量或密码文件读。
 *       写进仓库等于把凭据公开；写在命令行里会进 shell 历史、{@code ps} 输出和编排审计日志。</li>
 *   <li><b>密码不出现在任何日志里</b>，包括失败路径：校验失败的日志只说明「哪条规则没过」，
 *       不回显收到的值。</li>
 *   <li><b>已存在且未要求重置时什么都不做</b>：初始化命令被误跑第二次不应该悄悄改掉密码，
 *       否则一次手滑就把自己锁在系统外面。</li>
 * </ol>
 *
 * <p>重置密码时会**撤销该账号的全部会话**：旧密码泄露时，光换密码不踢人等于没换。
 */
@Service
public class OwnerBootstrapService {

    private static final Logger log = LoggerFactory.getLogger(OwnerBootstrapService.class);

    /** 只做「看起来像邮箱」的检查；真正的送达验证不在本任务范围。 */
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final OwnerAccountMapper accountMapper;

    private final AuthSessionMapper sessionMapper;

    private final PasswordEncoder passwordEncoder;

    private final OwnerInitProperties properties;

    public OwnerBootstrapService(OwnerAccountMapper accountMapper,
                                 AuthSessionMapper sessionMapper,
                                 PasswordEncoder passwordEncoder,
                                 OwnerInitProperties properties) {
        this.accountMapper = accountMapper;
        this.sessionMapper = sessionMapper;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    /**
     * 执行结果。用枚举而不是布尔：命令行要打印「跳过」和「失败」的不同原因，
     * 退出码也要区分（跳过是 0，失败是非 0）。
     */
    public enum Outcome {
        CREATED,
        RESET,
        SKIPPED_EXISTS
    }

    @Transactional
    public Outcome run() {
        String email = requireEmail();
        String normalizedEmail = AuthService.normalizeEmail(email);
        String password = readPassword();
        validatePassword(password);

        OwnerAccount existing = accountMapper.selectOne(
                new LambdaQueryWrapper<OwnerAccount>().eq(OwnerAccount::getNormalizedEmail, normalizedEmail));

        if (existing != null && !properties.isResetPassword()) {
            log.warn("Owner 账号已存在且未指定 --app.init-owner.reset-password=true，跳过初始化 email={}", email);
            return Outcome.SKIPPED_EXISTS;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String hash = passwordEncoder.encode(password);

        if (existing != null) {
            existing.setPasswordHash(hash);
            existing.setPasswordChangedAt(now);
            existing.setUpdatedAt(now);
            existing.setState(OwnerAccount.STATE_ACTIVE);
            accountMapper.updateById(existing);
            int revoked = sessionMapper.revokeAllForUser(existing.getId(),
                    AuthSession.REVOKED_PASSWORD_RESET, now);
            log.info("已重置 Owner 密码并撤销其全部会话 userId={} revokedSessions={}", existing.getId(), revoked);
            return Outcome.RESET;
        }

        OwnerAccount account = new OwnerAccount();
        account.setEmail(email);
        account.setNormalizedEmail(normalizedEmail);
        account.setDisplayName(displayNameOrDefault());
        account.setPasswordHash(hash);
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setPasswordChangedAt(now);
        account.setCreatedAt(now);
        account.setUpdatedAt(now);
        // 主键必须在 insert 之前定下来：owner_id 与 id 相同（M1 单 Owner，D-M1-01），
        // 而 MyBatis-Plus 默认把 null 字段排除出 INSERT 列表——先插再补会让 owner_id 那一列
        // 直接撞上 NOT NULL 约束。所以显式生成 ID，两个字段一次写进去。
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        accountMapper.insert(account);
        log.info("已创建 Owner 账号 userId={} email={}", account.getId(), email);
        return Outcome.CREATED;
    }

    private String requireEmail() {
        String email = properties.getEmail();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException(
                    "缺少 app.init-owner.email：请用 --app.init-owner.email=... 指定 Owner 邮箱");
        }
        String trimmed = email.trim();
        if (trimmed.length() > 254 || !EMAIL_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalStateException("app.init-owner.email 不是合法邮箱地址");
        }
        return trimmed;
    }

    /**
     * 读取密码。文件优先于环境变量：K8s 挂载 Secret 文件时，环境变量里往往还留着旧值。
     */
    private String readPassword() {
        String file = properties.getPasswordFile();
        if (file != null && !file.isBlank()) {
            try {
                // 不 trim 尾部以外的内容：编辑器常在文件末尾留一个换行，那是格式而不是密码的一部分。
                String content = Files.readString(Path.of(file), StandardCharsets.UTF_8);
                return stripTrailingNewline(content);
            } catch (IOException ex) {
                throw new IllegalStateException("无法读取 app.init-owner.password-file 指定的文件", ex);
            }
        }
        String envName = properties.getPasswordEnv();
        String value = envName == null ? null : System.getenv(envName);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException(
                    "缺少 Owner 密码：请设置环境变量 " + envName + " 或用 --app.init-owner.password-file 指定文件");
        }
        return value;
    }

    private void validatePassword(String password) {
        int min = properties.getMinPasswordLength();
        if (password.length() < min) {
            // 只报长度规则，不回显密码本身，也不提示具体字符。
            throw new IllegalStateException("Owner 密码长度不足 " + min + " 位");
        }
        if (password.length() > 128) {
            throw new IllegalStateException("Owner 密码长度超过 128 位");
        }
    }

    private String displayNameOrDefault() {
        String displayName = properties.getDisplayName();
        return displayName == null || displayName.isBlank() ? "Owner" : displayName.trim();
    }

    private static String stripTrailingNewline(String value) {
        int end = value.length();
        while (end > 0 && (value.charAt(end - 1) == '\n' || value.charAt(end - 1) == '\r')) {
            end--;
        }
        return value.substring(0, end);
    }

    /** 供命令行入口打印：把结果翻译成中文说明，避免运维去猜枚举名。 */
    public static String describe(Outcome outcome, String email) {
        return switch (outcome) {
            case CREATED -> "已创建 Owner 账号 " + email;
            case RESET -> "已重置 Owner 密码并撤销其全部会话 " + email;
            case SKIPPED_EXISTS -> "Owner 账号已存在，未做任何修改 " + email;
        };
    }
}
