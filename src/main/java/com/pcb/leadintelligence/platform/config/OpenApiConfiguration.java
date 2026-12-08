package com.pcb.leadintelligence.platform.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3 文档元数据与安全方案。真实路径以冻结的契约文件为准（{@code contracts/openapi/}），
 * 这里提供标题、版本、Bearer 方案，供 Swagger UI 与 {@code compare_runtime.py} 做机器比对。
 *
 * <p>为什么在这里声明 {@code bearerAuth} 而不是等控制器上打注解：契约文件顶层写了
 * {@code security: [{bearerAuth: []}]}，运行时文档若缺同名 securityScheme，Swagger UI 的
 * 「Authorize」按钮不会出现，契约比对也会把一个纯文档差异报成漂移。名字 {@code bearerAuth}
 * 与契约逐字一致，改一边必须改另一边。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OpenApiConfiguration {

    /** 与 {@code contracts/openapi/pcb-v1.yaml} 的 {@code components.securitySchemes} 同名。 */
    public static final String BEARER_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI pcbOpenApi(
            @Value("${app.openapi.title:PCB Lead Intelligence API}") String title,
            @Value("${app.openapi.version:0.1.0}") String version,
            @Value("${app.openapi.description:}") String description) {
        return new OpenAPI()
                .info(new Info().title(title).version(version).description(description))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("10 分钟访问令牌；刷新令牌在 HttpOnly Cookie 中（M1 D-M1-27）。")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }
}
