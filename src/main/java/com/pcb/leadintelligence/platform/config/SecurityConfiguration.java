package com.pcb.leadintelligence.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.CsrfGuardFilter;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.SecurityErrorWriter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * API 角色的 HTTP 安全基线：默认拒绝一切，只有运维、文档与认证入口匿名可达。
 *
 * <p>J05 起装配 {@code oauth2ResourceServer}：access 令牌的签名、时效、受众与
 * {@code sid} 会话状态由 {@code JwtDecoder} 的校验器链负责（见
 * {@code auth.security.AuthSecurityConfiguration}），这里只决定「哪些路径要令牌」。
 *
 * <p>三条与契约直接相关的决定：
 * <ul>
 *   <li><b>认证五端点匿名放行</b>：{@code /auth/csrf}、{@code /auth/login}、{@code /auth/refresh}、
 *       {@code /auth/logout} 在拿到令牌前就要能调用；{@code /auth/me} 则必须带令牌，因此**不在**放行列表里。</li>
 *   <li><b>CSRF 仍关闭 Spring 自带的实现</b>，改用 {@link CsrfGuardFilter}：契约只要求保护
 *       「靠 cookie 认证的三个写操作」，Spring 的默认实现会给全部写操作发令牌，
 *       而其余接口用的是 Bearer 令牌，浏览器不会自动附加，本来就不存在 CSRF 面。</li>
 *   <li><b>401/403 的错误体由本类统一输出</b>：Resource Server 的默认 entry point 会写
 *       {@code WWW-Authenticate} 头并返回空体，Vue 的 {@code isErrorEnvelope} 会认不出来。</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfiguration {

    /** 匿名可达：健康探针、运行信息、OpenAPI 文档。 */
    private static final String[] PUBLIC_PATHS = {
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/v3/api-docs",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui.html",
            "/swagger-ui/**"
    };

    /**
     * 认证入口：必须在拿到令牌前可调用。
     *
     * <p>{@code /auth/me} 刻意不在此列——它是「我是谁」的权威回答，匿名调用没有意义，
     * 放行反而会让一个漏带令牌的前端 bug 表现成「资料为空」而不是 401。
     */
    private static final String[] AUTH_ENTRY_PATHS = {
            "/api/v1/auth/csrf",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout"
    };

    @Bean
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http,
                                                      SecurityErrorWriter errorWriter,
                                                      CsrfGuardFilter csrfGuardFilter) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // ERROR 派发必须放行：安全链里的异常会以 ERROR 派发重新进入容器，
                        // 不放行时会被「默认拒绝」改写成一个与真实原因无关的 401（J24 压测复现）。
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .requestMatchers(AUTH_ENTRY_PATHS).permitAll()
                        // 默认拒绝：新增业务接口必须显式声明权限，漏配即 401 而不是静默开放。
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> {
                        })
                        .authenticationEntryPoint(authenticationEntryPoint(errorWriter))
                        .accessDeniedHandler(accessDeniedHandler(errorWriter)))
                // 放在 Bearer 认证之前：CSRF 校验与令牌解析无关，先挡掉明显非法的写请求，
                // 也避免「无令牌 + 无 CSRF」时先被 401 掩盖掉真正的 CSRF 失败。
                .addFilterBefore(csrfGuardFilter, BearerTokenAuthenticationFilter.class)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(authenticationEntryPoint(errorWriter))
                        .accessDeniedHandler(accessDeniedHandler(errorWriter)));
        return http.build();
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(SecurityErrorWriter errorWriter) {
        return (request, response, ex) -> {
            // J24 压测发现：连接池饱和时 SessionStateValidator 的会话查询拿不到连接，
            // 异常沿 ProviderManager 包装成 InternalAuthenticationServiceException，
            // 此前一律落成 401 UNAUTHENTICATED —— 客户端会误判「令牌失效」而去刷新/登出。
            // 按 CHG-01 的口径（请求未产生副作用的容量失败 → 503）改为 503 SERVICE_UNAVAILABLE，
            // 让调用方按可重试处理。
            if (hasCapacityFailure(ex)) {
                errorWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                        ErrorKey.SERVICE_UNAVAILABLE, "Capacity temporarily unavailable, retry later.");
                return;
            }
            errorWriter.write(request, response, HttpStatus.UNAUTHORIZED,
                    ErrorKey.UNAUTHENTICATED, "Authentication required.");
        };
    }

    /** 沿 cause 链找容量类失败（连接池超时、库不可用、语句超时）。 */
    private static boolean hasCapacityFailure(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (current instanceof org.springframework.dao.DataAccessException) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler(SecurityErrorWriter errorWriter) {
        return (request, response, ex) -> errorWriter.write(request, response, HttpStatus.FORBIDDEN,
                ErrorKey.FORBIDDEN, "Permission denied.");
    }

    /** 供安全过滤器链与控制器共用同一个序列化配置（UTC、非空省略、毫秒时间戳）。 */
    @Bean
    public SecurityErrorWriter securityErrorWriter(ObjectMapper objectMapper) {
        return new SecurityErrorWriter(objectMapper);
    }
}
