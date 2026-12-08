package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录限流的判定规则。
 *
 * <p>这里测的是「什么时候开始拒绝、拒绝多久、什么情况下清空」，不测计时精度：
 * 依赖真实时钟的断言会在负载高的机器上随机失败，窗口行为用可注入的小窗口来覆盖。
 */
class LoginRateLimiterTest {

    private static final String IP = "203.0.113.7";
    private static final String EMAIL = "owner@example.invalid";

    private AuthProperties properties;

    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        properties = new AuthProperties();
        properties.getLoginLimit().setEnabled(true);
        properties.getLoginLimit().setMaxAttempts(3);
        properties.getLoginLimit().setWindow(Duration.ofMinutes(15));
        properties.getLoginLimit().setBlock(Duration.ofMinutes(15));
        limiter = new LoginRateLimiter(properties);
    }

    @Test
    void belowThresholdIsNotBlocked() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        assertThat(limiter.retryAfterSeconds(IP, EMAIL)).isEmpty();
    }

    @Test
    void reachingThresholdBlocksAndReportsPositiveRetryAfter() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        OptionalLong retryAfter = limiter.retryAfterSeconds(IP, EMAIL);
        assertThat(retryAfter).isPresent();
        // 契约要求 Retry-After 是「至少 1 秒」的整数；向上取整后不能是 0。
        assertThat(retryAfter.getAsLong()).isPositive();
    }

    @Test
    void differentEmailFromSameIpIsTrackedSeparately() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        assertThat(limiter.retryAfterSeconds(IP, "other@example.invalid")).isEmpty();
    }

    @Test
    void differentIpForSameEmailIsTrackedSeparately() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        assertThat(limiter.retryAfterSeconds("198.51.100.9", EMAIL)).isEmpty();
    }

    @Test
    void emailCaseIsNotADistinguishingFactor() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        // 换个大小写不能把计数清零，否则「大小写混写」就是绕过限流的口令。
        assertThat(limiter.retryAfterSeconds(IP, "OWNER@Example.Invalid")).isPresent();
    }

    @Test
    void successClearsTheCounter() {
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordSuccess(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);
        limiter.recordFailure(IP, EMAIL);

        assertThat(limiter.retryAfterSeconds(IP, EMAIL)).isEmpty();
    }

    @Test
    void disabledLimiterNeverBlocks() {
        properties.getLoginLimit().setEnabled(false);
        LoginRateLimiter disabled = new LoginRateLimiter(properties);

        for (int i = 0; i < 20; i++) {
            disabled.recordFailure(IP, EMAIL);
        }

        assertThat(disabled.retryAfterSeconds(IP, EMAIL)).isEmpty();
    }

    @Test
    void failuresOutsideTheWindowDoNotAccumulate() throws InterruptedException {
        properties.getLoginLimit().setWindow(Duration.ofMillis(120));
        LoginRateLimiter shortWindow = new LoginRateLimiter(properties);

        shortWindow.recordFailure(IP, EMAIL);
        shortWindow.recordFailure(IP, EMAIL);
        Thread.sleep(200);
        shortWindow.recordFailure(IP, EMAIL);

        // 前两次落在旧窗口里，已经过期；第三次是新窗口的第一次，不该被拒。
        assertThat(shortWindow.retryAfterSeconds(IP, EMAIL)).isEmpty();
    }
}
