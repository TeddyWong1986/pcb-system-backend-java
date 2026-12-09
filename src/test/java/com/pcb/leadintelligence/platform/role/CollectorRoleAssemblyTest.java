package com.pcb.leadintelligence.platform.role;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Collector 角色装配（J11 独立采集 Worker）：非 Web 进程、无 HTTP 端点，
 * 与 Worker 同属「无 Servlet 容器」一族，但装配的是采集执行器而不是作业调度。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.role=collector")
@ActiveProfiles("local")
class CollectorRoleAssemblyTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void collectorRoleHasNoWebServerAndOwnRoleHolder() {
        assertThat(context.getBean(RunRoleHolder.class).role()).isEqualTo(RunRole.COLLECTOR);
        assertThat(context).isNotInstanceOf(
                org.springframework.boot.web.context.WebServerApplicationContext.class);
    }
}
