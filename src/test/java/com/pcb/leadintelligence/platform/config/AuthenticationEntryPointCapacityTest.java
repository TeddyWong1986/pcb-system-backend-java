package com.pcb.leadintelligence.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.platform.web.SecurityErrorWriter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * J24 压测复现的认证失败分类：容量失败必须是 503，令牌问题才是 401。
 *
 * <p>背景：64 并发压列表时连接池被打满，会话校验的查询拿不到连接，
 * ProviderManager 把异常包成 {@link InternalAuthenticationServiceException}；
 * 修复前一律走 401，客户端会按「令牌失效」去刷新甚至登出，把容量问题放大成登录风暴。
 */
class AuthenticationEntryPointCapacityTest {

    // 应用里的 ObjectMapper 由 Spring Boot 配好 JSR-310；测试直接 new 时必须自己注册模块，
    // 否则 ApiErrorResponse.timestamp（Instant）序列化会抛 InvalidDefinitionException。
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private AuthenticationEntryPoint entryPoint() {
        return new SecurityConfiguration().authenticationEntryPoint(new SecurityErrorWriter(objectMapper));
    }

    @Test
    void poolCapacityFailureIsReportedAs503InsteadOf401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint().commence(request, response, new InternalAuthenticationServiceException(
                "PreparedStatementCallback; connection is not available, request timed out after 3000ms",
                new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection")));

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("SERVICE_UNAVAILABLE");
    }

    @Test
    void invalidTokenStillReturns401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint().commence(request, response, new InvalidBearerTokenException("Session is no longer active."));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("UNAUTHENTICATED");
    }
}
