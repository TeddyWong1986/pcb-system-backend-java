package com.pcb.leadintelligence.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.dto.AuthUser;
import com.pcb.leadintelligence.auth.dto.LoginPayload;
import com.pcb.leadintelligence.auth.dto.LoginResult;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.auth.security.LoginRateLimiter;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * 登录用例。
 *
 * <p>关键决策：
 * <ul>
 *   <li><b>凭据错误一律 400 {@code INVALID_CREDENTIALS}</b>，不区分「邮箱不存在」与「密码错误」，
 *       也不区分「账号被禁用」——任何区分都会变成账号枚举接口；</li>
 *   <li><b>邮箱不存在时也跑一次 BCrypt</b>：否则「快速返回 = 该邮箱不存在」本身就泄露了信息，
 *       攻击者可以据此批量筛出真实账号；</li>
 *   <li><b>限流先于密码校验</b>：被限流时不应该继续消耗 BCrypt 的 CPU，也不应该让攻击者
 *       通过响应时间推断密码是否正确；</li>
 *   <li>密码按原值处理（不 trim）：前后空格是密码的一部分，替用户「纠正」会让某些密码永远登不上。</li>
 * </ul>
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final OwnerAccountMapper accountMapper;

    private final PasswordEncoder passwordEncoder;

    private final AuthSessionService sessionService;

    private final LoginRateLimiter rateLimiter;

    /**
     * 邮箱不存在时用来消耗等量时间的哈希。
     *
     * <p>**启动时用随机口令现算**，而不是写死一个字面量：写死的哈希一旦不是合法 BCrypt
     * （很容易抄错一位），{@code matches} 会立刻返回 false 而不做任何计算，
     * 「账号不存在所以响应特别快」这条旁路就又回来了。现算的成本只在启动时付一次。
     */
    private final String dummyHash;

    public AuthService(OwnerAccountMapper accountMapper,
                       PasswordEncoder passwordEncoder,
                       AuthSessionService sessionService,
                       LoginRateLimiter rateLimiter) {
        this.accountMapper = accountMapper;
        this.passwordEncoder = passwordEncoder;
        this.sessionService = sessionService;
        this.rateLimiter = rateLimiter;
        this.dummyHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
    }

    /** 登录结果：对外数据 + 需要写进 cookie 的 refresh 原文。 */
    public record LoginOutcome(LoginResult result, String refreshToken, java.time.Duration refreshMaxAge) {
    }

    public LoginOutcome login(LoginPayload payload, String clientIp, String userAgent) {
        String normalizedEmail = normalizeEmail(payload.email());

        OptionalLong retryAfter = rateLimiter.retryAfterSeconds(clientIp, normalizedEmail);
        if (retryAfter.isPresent()) {
            log.warn("登录被限流 ip={} retryAfterSeconds={}", clientIp, retryAfter.getAsLong());
            throw new BusinessException(ErrorKey.RATE_LIMITED, "Too many login attempts.",
                    ErrorDetails.of(ErrorKey.RATE_LIMITED.name(),
                            java.util.Map.of("retryAfterSeconds", retryAfter.getAsLong())));
        }

        Optional<OwnerAccount> found = findByNormalizedEmail(normalizedEmail);
        if (found.isEmpty()) {
            // 仍然跑一次 BCrypt，让「不存在」与「密码错」的耗时接近。
            passwordEncoder.matches(payload.password(), dummyHash);
            rateLimiter.recordFailure(clientIp, normalizedEmail);
            throw invalidCredentials();
        }

        OwnerAccount account = found.get();
        if (!passwordEncoder.matches(payload.password(), account.getPasswordHash())) {
            rateLimiter.recordFailure(clientIp, normalizedEmail);
            throw invalidCredentials();
        }
        if (!account.isActive()) {
            // 密码正确但账号被禁用：同样只回 400，不告诉对方「密码是对的」。
            rateLimiter.recordFailure(clientIp, normalizedEmail);
            log.warn("已禁用账号尝试登录 userId={}", account.getId());
            throw invalidCredentials();
        }

        rateLimiter.recordSuccess(clientIp, normalizedEmail);
        AuthSessionService.IssuedSession issued = sessionService.start(account, clientIp, userAgent);
        LoginResult result = new LoginResult(AuthUser.of(account), issued.accessToken(), issued.expiresIn());
        return new LoginOutcome(result, issued.refreshToken(), issued.refreshMaxAge());
    }

    /** 当前登录用户资料，供 {@code GET /auth/me} 使用；查库而不是回显令牌内容，保证资料是最新的。 */
    public AuthUser currentUser(Long userId) {
        OwnerAccount account = accountMapper.selectById(userId);
        if (account == null || !account.isActive()) {
            throw new BusinessException(ErrorKey.UNAUTHENTICATED, "Session is no longer valid.");
        }
        return AuthUser.of(account);
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private Optional<OwnerAccount> findByNormalizedEmail(String normalizedEmail) {
        return Optional.ofNullable(accountMapper.selectOne(
                new LambdaQueryWrapper<OwnerAccount>().eq(OwnerAccount::getNormalizedEmail, normalizedEmail)));
    }

    private static BusinessException invalidCredentials() {
        return new BusinessException(ErrorKey.INVALID_CREDENTIALS, "Invalid email or password.");
    }
}
