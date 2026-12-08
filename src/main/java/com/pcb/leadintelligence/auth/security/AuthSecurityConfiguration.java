package com.pcb.leadintelligence.auth.security;

import com.pcb.leadintelligence.auth.config.AuthProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * JWT 编解码器与密码编码器。
 *
 * <p>编码器用 Nimbus 的 JWK 集合（带 {@code kid}）：将来轮换密钥时，只要把新旧两把公钥都放进
 * 校验集合、用新私钥签发，旧令牌在过期前仍然可用——这就是 {@code kid} 存在的意义。
 *
 * <p>解码器显式装配「签发者 + 时效」与「受众 + 会话状态」两组校验器。Nimbus 默认只校验时效，
 * 受众与会话状态必须自己加；漏掉受众校验，别处签发给其他服务的令牌就能直接进本服务。
 */
@Configuration(proxyBeanMethods = false)
public class AuthSecurityConfiguration {

    @Bean
    public PasswordEncoder passwordEncoder() {
        // strength 12：约 250ms/次。登录是低频操作，这点延迟换来的是离线爆破成本提高约 4 倍。
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public JwtEncoder jwtEncoder(AuthKeyProvider keyProvider) {
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(
                new com.nimbusds.jose.jwk.JWKSet(keyProvider.jwk())));
    }

    @Bean
    public JwtDecoder jwtDecoder(AuthKeyProvider keyProvider,
                                 AuthProperties properties,
                                 SessionStateValidator sessionStateValidator) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keyProvider.publicKey()).build();
        OAuth2TokenValidator<Jwt> defaults = JwtValidators.createDefaultWithIssuer(properties.getIssuer());
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(defaults, sessionStateValidator));
        return decoder;
    }

    /**
     * 阻止 Spring Boot 把 {@link CsrfGuardFilter} 当成普通 servlet 过滤器自动注册。
     *
     * <p>{@code @Component} 的 {@code Filter} 会被容器注册到**所有**请求上，那样它会在
     * Security 过滤器链之外再跑一遍；而它依赖 {@code SecurityErrorWriter} 输出契约错误体，
     * 两处执行顺序不确定。这里关掉自动注册，只让
     * {@code SecurityConfiguration} 把它插进安全链的确定位置。
     *
     * <p>单独放在一个 {@code @ConditionalOnWebApplication} 的嵌套配置里，而不是整类加条件：
     * 上面的密码编码器与 JWT 编解码器在 worker / migration 角色里也被服务层用到，
     * 整类加条件会让非 Web 角色缺 bean 起不来。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class ServletFilterRegistration {

        @Bean
        public FilterRegistrationBean<CsrfGuardFilter> csrfGuardFilterRegistration(CsrfGuardFilter filter) {
            FilterRegistrationBean<CsrfGuardFilter> registration = new FilterRegistrationBean<>(filter);
            registration.setEnabled(false);
            return registration;
        }
    }
}
