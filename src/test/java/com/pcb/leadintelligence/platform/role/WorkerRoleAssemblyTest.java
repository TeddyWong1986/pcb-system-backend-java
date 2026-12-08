package com.pcb.leadintelligence.platform.role;

import com.pcb.leadintelligence.platform.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Worker 角色装配：不能出现 Servlet 容器与安全过滤链，否则会白占端口、白吃内存。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"app.role=worker", "spring.kafka.listener.auto-startup=false"})
@ActiveProfiles("local")
class WorkerRoleAssemblyTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void workerRoleDoesNotWireWebOrSecurity() {
        assertThat(context.getBean(RunRoleHolder.class).role()).isEqualTo(RunRole.WORKER);
        assertThat(context.getBeanProvider(SecurityConfiguration.class).stream()).isEmpty();
        assertThat(context.containsBean("springSecurityFilterChain")).isFalse();
    }
}
