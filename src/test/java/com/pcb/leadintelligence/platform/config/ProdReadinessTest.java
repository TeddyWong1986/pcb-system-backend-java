package com.pcb.leadintelligence.platform.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 生产就绪语义：readiness 必须计入数据库，数据库不可达时返回 503 而不是「就绪」。
 *
 * <p>测试环境没有 PostgreSQL，因此这里断言的是「DOWN」这条路径；真正的「UP」路径需要 J03 起
 * 用 Testcontainers 起库后补。断言用 503 而非 DOWN 文本，是为了固定住「摘流量」这个对外行为。
 */
@SpringBootTest(properties = {"app.role=api", "spring.datasource.url=jdbc:postgresql://127.0.0.1:1/pcb"})
@AutoConfigureMockMvc
@ActiveProfiles("prod")
class ProdReadinessTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void readinessFailsWhenDatabaseIsUnreachable() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void livenessStaysUpWhenDatabaseIsUnreachable() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
