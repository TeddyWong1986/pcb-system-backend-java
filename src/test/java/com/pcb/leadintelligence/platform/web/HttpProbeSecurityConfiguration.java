package com.pcb.leadintelligence.platform.web;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 只给探针路径开一条独立的安全过滤器链（测试类路径，不进生产 jar）。
 *
 * <p>为什么不用 {@code @AutoConfigureMockMvc(addFilters = false)}：那样会连 401 分支一起关掉，
 * 而「未认证访问业务路径仍返回统一封套」正是 J02 要证明的完成标准之一。这里用
 * {@code securityMatcher} 只匹配 {@code /api/v1/probe/**}，主链保持原样——探针放行，业务路径照旧 401。
 */
@TestConfiguration(proxyBeanMethods = false)
public class HttpProbeSecurityConfiguration {

    @Bean
    @Order(0)
    public SecurityFilterChain httpProbeFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/api/v1/probe/**")
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
