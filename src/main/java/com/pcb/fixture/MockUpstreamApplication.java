package com.pcb.fixture;

import org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * 仿真上游角色（{@code --app.role=mock-upstream}）的专用启动源（J26）。
 *
 * <p>为什么不复用 {@code PcbLeadIntelligenceApplication}：那个入口扫描整个
 * {@code com.pcb.leadintelligence}，夹具角色没有数据源，业务 Service（如
 * {@code AiRunService}）的 Mapper 依赖会直接把上下文刷新打挂——J25 记录为 L2。
 * 夹具只需要一个 REST 控制器，因此这里把扫描范围收敛到 {@code leadgen.mock} 一个包，
 * 「无数据库、无 Redis、无鉴权」由类型可见性保证，而不是靠运维少配一个 profile。
 *
 * <p>本类必须放在 {@code com.pcb.leadintelligence} 之外：{@code @SpringBootApplication}
 * 同时是 {@code @Configuration}，落在业务扫描根之内会被 API/Worker 进程顺带扫到，
 * 那份 {@code exclude} 就会作用到主上下文，把数据源自动配置一起关掉。
 *
 * <p>被排除的自动配置都依赖夹具不需要的外部设施：数据源/迁移（无库）、Redis（不计数）、
 * Spring Security 默认链（夹具在内网，且默认链会给 {@code /health} 加 401）。管理端口的默认
 * 安全链一并不装配，否则它会向已被排除的 {@code HttpSecurity} 取依赖而启动失败。
 */
@SpringBootApplication(scanBasePackages = "com.pcb.leadintelligence.leadgen.mock",
        exclude = {
                DataSourceAutoConfiguration.class,
                FlywayAutoConfiguration.class,
                RedisAutoConfiguration.class,
                SecurityAutoConfiguration.class,
                UserDetailsServiceAutoConfiguration.class,
                ManagementWebSecurityAutoConfiguration.class
        })
public class MockUpstreamApplication {
}
