package com.pcb.leadintelligence.platform.config;

import com.pcb.leadintelligence.platform.role.RunRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * API 角色专属装配。J02 起 HTTP 底座、J05 起认证入口都挂在这个配置下。
 *
 * <p>角色用 {@code app.role} 显式判断：Worker 进程不加载任何对外 HTTP 组件，迁移进程只跑 Flyway。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.role", havingValue = "api", matchIfMissing = true)
public class ApiRoleConfiguration {

    public static final RunRole ROLE = RunRole.API;
}
