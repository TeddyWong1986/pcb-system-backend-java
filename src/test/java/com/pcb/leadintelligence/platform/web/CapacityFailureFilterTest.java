package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationServiceException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * J24 压测复现的兜底出口：容量失败 → 503 封套；其它异常原样抛出，不掩盖真实缺陷。
 */
class CapacityFailureFilterTest {

    private final CapacityFailureFilter filter =
            new CapacityFailureFilter(new SecurityErrorWriter(new ObjectMapper().findAndRegisterModules()));

    @Test
    void capacityFailureEscapingFilterChainBecomes503() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            throw new AuthenticationServiceException("Session state is temporarily unavailable.",
                    new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection"));
        });

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("SERVICE_UNAVAILABLE");
    }

    @Test
    void unrelatedRuntimeExceptionIsRethrown() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
    }
}
