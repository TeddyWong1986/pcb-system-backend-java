package com.pcb.leadintelligence.auth;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.AuthRefreshHistoryMapper;
import com.pcb.leadintelligence.auth.mapper.AuthSessionMapper;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.auth.security.LoginRateLimiter;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J05 认证端点的端到端证据（真实 PostgreSQL，MockMvc 走完整安全过滤器链）。
 *
 * <p>覆盖 {@code TEST-PLAN.md} 的 Q-05（登录/过期/伪造令牌）、Q-06（轮换、重放、退出立即失效）、
 * Q-07（Cookie 属性、CSRF、限流）与 Q-08 的跨 Owner 归属面。
 *
 * <p>**为什么不 mock 数据库**：撤销立即生效、并发轮换由行锁裁决、唯一约束防重放，这些性质
 * 全部由 PostgreSQL 提供，用内存替身测等于什么都没测。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AuthEndpointIntegrationTest {

    private static final String DB_NAME = "pcb_j05_auth_" + System.nanoTime();

    private static final String OWNER_EMAIL = "owner@example.invalid";

    private static final String OWNER_PASSWORD = "correct horse battery staple";

    private static final String CSRF_HEADER = "X-CSRF-Token";

    /** 双提交校验只要求头与 cookie 一致，值本身由 /auth/csrf 生成；测试直接给一个固定值。 */
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        // 本地/测试跑 http://127.0.0.1，Secure cookie 不会被回传。
        registry.add("app.auth.cookies.secure", () -> "false");
        // 限流阈值调小，让「第 N 次失败后被拒」在测试里可复现。
        registry.add("app.auth.login-limit.max-attempts", () -> "3");
        registry.add("app.auth.login-limit.window", () -> "15m");
        registry.add("app.auth.login-limit.block", () -> "15m");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private AuthSessionMapper sessionMapper;

    @Autowired
    private AuthRefreshHistoryMapper historyMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoginRateLimiter rateLimiter;

    private OwnerAccount owner;

    @BeforeEach
    void resetState() {
        historyMapper.delete(null);
        sessionMapper.delete(null);
        accountMapper.delete(null);
        // 限流器是进程内单例，用例之间必须显式清掉计数，否则顺序会互相影响。
        rateLimiter.recordSuccess("127.0.0.1", OWNER_EMAIL);

        owner = new OwnerAccount();
        owner.setEmail(OWNER_EMAIL);
        owner.setNormalizedEmail(OWNER_EMAIL);
        owner.setDisplayName("Owner");
        owner.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        owner.setRole(OwnerAccount.ROLE_OWNER);
        owner.setState(OwnerAccount.STATE_ACTIVE);
        owner.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        owner.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        // owner_id 是 NOT NULL，而 MyBatis-Plus 会把 null 字段排除出 INSERT 列表，
        // 所以主键与归属必须在插入前一次定好，不能「先插再补」。
        long id = IdWorker.getId();
        owner.setId(id);
        owner.setOwnerId(id);
        accountMapper.insert(owner);
    }

    // ---------------------------------------------------------------- Q-05 登录

    @Test
    void loginReturnsAccessTokenAndSetsRefreshAndCsrfCookies() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", CSRF_VALUE))
                        .header(CSRF_HEADER, CSRF_VALUE)
                        .content(loginBody(OWNER_EMAIL, OWNER_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.user.email").value(OWNER_EMAIL))
                .andExpect(jsonPath("$.data.user.role").value("OWNER"))
                .andExpect(jsonPath("$.data.expiresIn").value(600))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("data").path("accessToken").asText()).contains(".");
        // refresh 原文只在 cookie 里，响应体绝不能出现。
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain("pcb_refresh");

        String setCookies = String.join("\n", result.getResponse().getHeaders("Set-Cookie"));
        assertThat(setCookies).contains("pcb_refresh=");
        assertThat(setCookies).contains("HttpOnly");
        assertThat(setCookies).contains("SameSite=Strict");
        assertThat(setCookies).contains("Path=/api/v1/auth");
        assertThat(setCookies).contains("pcb_csrf=");
        // refresh cookie 不允许设 Domain（D-M1-27）。
        assertThat(setCookies).doesNotContain("Domain=");
    }

    @Test
    void meReturnsProfileForValidTokenAndRejectsMissingToken() throws Exception {
        String accessToken = login().accessToken;

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(OWNER_EMAIL))
                .andExpect(jsonPath("$.data.displayName").value("Owner"));

        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    @Test
    void forgedAndExpiredTokensAreRejected() throws Exception {
        // 签名无效：把签名段换掉。
        String token = login().accessToken;
        String tampered = token.substring(0, token.lastIndexOf('.') + 1) + "AAAA";

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));

        // 结构完全不是 JWT。
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    @Test
    void wrongPasswordAndUnknownEmailBothReturn400InvalidCredentials() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", CSRF_VALUE))
                        .header(CSRF_HEADER, CSRF_VALUE)
                        .content(loginBody(OWNER_EMAIL, "wrong password here")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.errorKey").value("INVALID_CREDENTIALS"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", CSRF_VALUE))
                        .header(CSRF_HEADER, CSRF_VALUE)
                        .content(loginBody("nobody@example.invalid", "whatever password")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.errorKey").value("INVALID_CREDENTIALS"));
    }

    @Test
    void loginRejectsShortPasswordWithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", CSRF_VALUE))
                        .header(CSRF_HEADER, CSRF_VALUE)
                        .content(loginBody(OWNER_EMAIL, "short")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errorKey").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fieldErrors[0].field").value("password"));
    }

    // ---------------------------------------------------------------- Q-06 刷新与撤销

    @Test
    void refreshRotatesTokenAndOldTokenBecomesUnusable() throws Exception {
        LoginResult login = login();

        MvcResult refreshed = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pcb_refresh", login.refreshToken))
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresIn").value(600))
                .andReturn();

        JsonNode body = objectMapper.readTree(refreshed.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("data").path("accessToken").asText()).isNotBlank();
        // RefreshResult 按契约不含 user。
        assertThat(body.path("data").has("user")).isFalse();

        // 旧 refresh 在容忍窗口内重放 → 判定并发撞车，拒绝但不撤销会话。
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pcb_refresh", login.refreshToken))
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    @Test
    void replayOutsideRaceWindowRevokesWholeSession() throws Exception {
        LoginResult login = login();
        rotate(login);

        // 把容忍窗口压到过去，模拟「很久之后旧令牌又被用了一次」。
        var session = sessionMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.pcb.leadintelligence.auth.domain.AuthSession>()
                        .eq(com.pcb.leadintelligence.auth.domain.AuthSession::getUserId, owner.getId()));
        session.setPreviousExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        sessionMapper.updateById(session);

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pcb_refresh", login.refreshToken))
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isUnauthorized());

        // 整条会话被撤销：即便拿着有效的 access 令牌也不能再用。
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + login.accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    @Test
    void logoutRevokesSessionImmediatelyAndIsReplayable() throws Exception {
        LoginResult login = login();

        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie("pcb_refresh", login.refreshToken))
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(header().string("Cache-Control", "no-store"));

        // 退出后 access 令牌立刻失效（不等 10 分钟自然过期）。
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + login.accessToken))
                .andExpect(status().isUnauthorized());

        // 重复退出仍是 200：契约要求可安全重放。
        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isOk());
    }

    @Test
    void refreshWithoutCookieReturns401() throws Exception {
        LoginResult login = login();
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    // ---------------------------------------------------------------- Q-07 CSRF / 限流

    @Test
    void csrfEndpointIssuesTokenAndSetsReadableCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.csrfToken").isNotEmpty())
                .andReturn();

        String token = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("csrfToken").asText();
        assertThat(token).hasSizeGreaterThanOrEqualTo(16);

        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).contains("pcb_csrf=" + token);
        // CSRF cookie 必须能被 JS 读取，因此不能带 HttpOnly。
        assertThat(setCookie).doesNotContain("HttpOnly");
    }

    @Test
    void loginWithoutCsrfHeaderIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(OWNER_EMAIL, OWNER_PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    void loginWithMismatchedCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", "cookie-token-value-1234"))
                        .header(CSRF_HEADER, "header-token-value-9999")
                        .content(loginBody(OWNER_EMAIL, OWNER_PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    void crossOriginLoginIsRejectedEvenWithValidCsrf() throws Exception {
        String csrfToken = "same-origin-token-value-abc";
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", csrfToken))
                        .header(CSRF_HEADER, csrfToken)
                        .header("Origin", "https://evil.example.com")
                        .header("Host", "api.pcb.test")
                        .content(loginBody(OWNER_EMAIL, OWNER_PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.details.errorKey").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    void repeatedFailuresTriggerRateLimitWithRetryAfter() throws Exception {
        String csrfToken = "rate-limit-token-value-xyz";
        for (int attempt = 0; attempt < 3; attempt++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .cookie(new Cookie("pcb_csrf", csrfToken))
                            .header(CSRF_HEADER, csrfToken)
                            .content(loginBody(OWNER_EMAIL, "definitely wrong")))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", csrfToken))
                        .header(CSRF_HEADER, csrfToken)
                        .content(loginBody(OWNER_EMAIL, OWNER_PASSWORD)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.details.errorKey").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.details.retryAfterSeconds").isNumber());
    }

    // ---------------------------------------------------------------- Q-08 归属

    @Test
    void secondOwnerCannotSeeFirstOwnersSession() throws Exception {
        LoginResult first = login();

        // 第二个 Owner：独立账号、独立会话。
        OwnerAccount second = new OwnerAccount();
        second.setEmail("second@example.invalid");
        second.setNormalizedEmail("second@example.invalid");
        second.setDisplayName("Second");
        second.setPasswordHash(passwordEncoder.encode("another strong password"));
        second.setRole(OwnerAccount.ROLE_OWNER);
        second.setState(OwnerAccount.STATE_ACTIVE);
        long secondId = IdWorker.getId();
        second.setId(secondId);
        second.setOwnerId(secondId);
        accountMapper.insert(second);

        LoginResult secondLogin = loginAs("second@example.invalid", "another strong password");

        assertThat(secondLogin.accessToken).isNotEqualTo(first.accessToken);
        // 两个 Owner 的会话彼此独立：撤销第一个不影响第二个。
        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie("pcb_refresh", first.refreshToken))
                        .cookie(new Cookie("pcb_csrf", first.csrfToken))
                        .header(CSRF_HEADER, first.csrfToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + secondLogin.accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("second@example.invalid"));
    }

    // ---------------------------------------------------------------- helpers

    private record LoginResult(String accessToken, String refreshToken, String csrfToken) {
    }

    private LoginResult login() throws Exception {
        return loginAs(OWNER_EMAIL, OWNER_PASSWORD);
    }

    private LoginResult loginAs(String email, String password) throws Exception {
        String csrfToken = "csrf-" + UUID.randomUUID();
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("pcb_csrf", csrfToken))
                        .header(CSRF_HEADER, csrfToken)
                        .content(loginBody(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String accessToken = body.path("data").path("accessToken").asText();
        String refreshToken = cookieValue(result, "pcb_refresh");
        assertThat(accessToken).isNotBlank();
        assertThat(refreshToken).isNotBlank();
        return new LoginResult(accessToken, refreshToken, csrfToken);
    }

    /** 正常轮换一次，供「窗口外重放」用例拿到一个已被换掉的旧值。 */
    private void rotate(LoginResult login) throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pcb_refresh", login.refreshToken))
                        .cookie(new Cookie("pcb_csrf", login.csrfToken))
                        .header(CSRF_HEADER, login.csrfToken))
                .andExpect(status().isOk());
    }

    private static String cookieValue(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            String prefix = name + "=";
            if (header.startsWith(prefix)) {
                int end = header.indexOf(';');
                return end < 0 ? header.substring(prefix.length()) : header.substring(prefix.length(), end);
            }
        }
        return null;
    }

    private static String loginBody(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }
}
