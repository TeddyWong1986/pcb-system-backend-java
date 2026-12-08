package com.pcb.leadintelligence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 骨架 smoke：不依赖数据库、Redis、Kafka，只验证 Web 装配、健康探针与默认安全策略。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DisplayName("API 骨架 smoke")
class ApiSkeletonSmokeTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void livenessIsUp() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void readinessIsUp() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void aggregateHealthIsUpAndPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void requestIdIsEchoedBack() throws Exception {
        mockMvc.perform(get("/actuator/health").header("X-Request-Id", "it-req-1"))
                .andExpect(header().string("X-Request-Id", "it-req-1"));
    }

    @Test
    void openApiDocumentIsPublic() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("PCB Lead Intelligence API"));
    }

    /**
     * 方言必须锁在 3.0：契约是 3.0.3，而 springdoc 默认输出 3.1。3.1 取消了 {@code nullable}，
     * 同一份字段在前端会从「可为 null」退化成「非空」，以后生成的客户端类型就和契约对不上。
     * 这里直接读运行时的文档，防止有人删掉 {@code springdoc.api-docs.version}。
     */
    @Test
    @DisplayName("运行时 OpenAPI 方言为 3.0.x 且声明 bearerAuth")
    void openApiDialectMatchesContract() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").value(org.hamcrest.Matchers.startsWith("3.0.")))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"))
                .andExpect(jsonPath("$.security[0].bearerAuth").exists());
    }

    @Test
    @DisplayName("业务路径未认证时按契约返回 401 结构化错误体")
    void businessEndpointsAreDeniedByDefault() throws Exception {
        mockMvc.perform(get("/api/v1/leads"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.details.errorKey").value("UNAUTHENTICATED"));
    }

    @Test
    void unknownPathsAreAlsoDeniedWithoutLeakingExistence() throws Exception {
        mockMvc.perform(get("/internal/secret"))
                .andExpect(status().isUnauthorized());
    }
}
