package com.pcb.leadintelligence.platform.role;

import com.pcb.leadintelligence.PcbLeadIntelligenceApplication;
import com.pcb.leadintelligence.platform.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * API 角色装配：Servlet 容器 + 安全过滤链 + 角色持有者都要在。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.role=api")
@ActiveProfiles("local")
class ApiRoleAssemblyTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void apiRoleWiresWebStackAndSecurity() {
        assertThat(context.getBean(RunRoleHolder.class).role()).isEqualTo(RunRole.API);
        assertThat(context.getBeanProvider(SecurityConfiguration.class).stream()).isNotEmpty();
        assertThat(context.containsBean("springSecurityFilterChain")).isTrue();
        assertThat(context).isInstanceOf(WebServerApplicationContext.class);
    }

    @Test
    void applicationClassIsTheOnlyEntryPoint() {
        assertThat(PcbLeadIntelligenceApplication.class.getPackageName())
                .isEqualTo("com.pcb.leadintelligence");
    }
}
