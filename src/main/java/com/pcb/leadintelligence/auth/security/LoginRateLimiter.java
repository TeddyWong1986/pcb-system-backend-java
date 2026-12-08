package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 登录失败限流（契约 {@code 429 RATE_LIMITED} + {@code Retry-After}）。
 *
 * <p>按「客户端 IP + 规范化邮箱」计数，而不是只按 IP：只按 IP 会让同一个 NAT 后的多个用户
 * 互相拖累；只按邮箱则会让攻击者换邮箱绕过。两者组合时，攻击者既要固定 IP 又要固定账号
 * 才能稳定触发，成本明显上升。
 *
 * <p>为什么放在进程内 {@link ConcurrentHashMap} 而不是 Redis：M1 是单实例部署
 * （BACKEND-DEPLOYMENT.md），进程内计数没有一致性问题；引入 Redis 会让登录路径多一个
 * 必须可用的外部依赖，Redis 挂掉就没人能登录。等真正多实例部署时（TBD-27）再换成 Redis
 * 实现，接口保持不变。
 *
 * <p>只统计**失败**：成功登录清零计数，避免正常用户偶发输错几次后被锁住。
 */
@Component
public class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    private final AuthProperties properties;

    private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

    private volatile Instant lastSweep = Instant.now();

    public LoginRateLimiter(AuthProperties properties) {
        this.properties = properties;
    }

    /**
     * @return 若当前请求应被拒绝，返回剩余秒数；否则 {@link java.util.OptionalLong#empty()}
     */
    public java.util.OptionalLong retryAfterSeconds(String clientIp, String normalizedEmail) {
        if (!properties.getLoginLimit().isEnabled()) {
            return java.util.OptionalLong.empty();
        }
        sweepIfDue();
        Attempt attempt = attempts.get(key(clientIp, normalizedEmail));
        if (attempt == null) {
            return java.util.OptionalLong.empty();
        }
        Instant now = Instant.now();
        Instant blockedUntil = attempt.blockedUntil;
        if (blockedUntil != null && blockedUntil.isAfter(now)) {
            long seconds = Math.max(1, java.time.Duration.between(now, blockedUntil).toSeconds());
            return java.util.OptionalLong.of(seconds);
        }
        return java.util.OptionalLong.empty();
    }

    public void recordFailure(String clientIp, String normalizedEmail) {
        if (!properties.getLoginLimit().isEnabled()) {
            return;
        }
        String key = key(clientIp, normalizedEmail);
        Instant now = Instant.now();
        attempts.compute(key, (ignored, current) -> {
            Attempt next = current == null || current.windowStart.plus(properties.getLoginLimit().getWindow()).isBefore(now)
                    ? new Attempt(now)
                    : current;
            int count = next.count.incrementAndGet();
            if (count >= properties.getLoginLimit().getMaxAttempts()) {
                next.blockedUntil = now.plus(properties.getLoginLimit().getBlock());
                log.warn("登录失败次数达到阈值，临时拒绝该来源的登录尝试 count={} ip={}", count, clientIp);
            }
            return next;
        });
    }

    public void recordSuccess(String clientIp, String normalizedEmail) {
        attempts.remove(key(clientIp, normalizedEmail));
    }

    /** 过期条目清理：无上限的 Map 会被大量随机邮箱撑爆内存。 */
    private void sweepIfDue() {
        Instant now = Instant.now();
        if (now.isBefore(lastSweep.plus(properties.getLoginLimit().getWindow()))) {
            return;
        }
        lastSweep = now;
        attempts.entrySet().removeIf(entry -> {
            Attempt attempt = entry.getValue();
            Instant expiry = attempt.blockedUntil != null ? attempt.blockedUntil : attempt.windowStart;
            return expiry.plus(properties.getLoginLimit().getWindow()).isBefore(now);
        });
    }

    private static String key(String clientIp, String normalizedEmail) {
        return (clientIp == null ? "-" : clientIp) + '|' + (normalizedEmail == null ? "-"
                : normalizedEmail.toLowerCase(Locale.ROOT));
    }

    private static final class Attempt {

        private final Instant windowStart;

        private final AtomicInteger count = new AtomicInteger();

        private volatile Instant blockedUntil;

        private Attempt(Instant windowStart) {
            this.windowStart = windowStart;
        }
    }
}
