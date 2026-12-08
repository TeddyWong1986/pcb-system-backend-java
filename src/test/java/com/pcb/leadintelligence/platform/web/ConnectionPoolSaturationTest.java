package com.pcb.leadintelligence.platform.web;

import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Q-03 的连接预算分支：连接池饱和时请求必须得到**受控 503**，而不是挂起或 500。
 *
 * <p>这条路径没法靠「随便打点并发」稳定复现——连接池是否耗尽取决于线程调度。
 * 因此这里用两类互补的证据：
 * <ol>
 *   <li><b>真实耗尽</b>：把 Hikari 池压到 1 条连接，用一条未提交的事务占住它，再发 HTTP 请求，
 *       断言拿到 503 / {@code SERVICE_UNAVAILABLE} 且响应体是冻结封套形状；</li>
 *   <li><b>异常映射</b>：让探针直接抛 Spring 的容量类异常，断言映射稳定，不依赖池的时序
 *       （生产里 JDBC 驱动抛出的正是这几个类型）。</li>
 * </ol>
 *
 * <p>必须用真实 PostgreSQL：连接耗尽的判定来自真实 Hikari，mock 掉 DataSource 就什么都证明不了。
 */
@SpringBootTest(properties = {
        "app.role=api",
        // 池压到 1 条、获取等待 250ms（Hikari 允许的最小值），让测试快速失败而不是等满默认 3s。
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.datasource.hikari.minimum-idle=0",
        "spring.datasource.hikari.connection-timeout=250",
        "spring.flyway.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"local", "http-probe"})
@Import({HttpProbeSecurityConfiguration.class, ConnectionPoolSaturationTest.CapacityProbeConfiguration.class})
class ConnectionPoolSaturationTest {

    private static final String DATABASE = "pcb_j04_pool";

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DATABASE);
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DATABASE));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private ExecutorService holder;

    @BeforeEach
    void requireRealPool() {
        assertThat(dataSource)
                .as("Q-03 需要真实 PostgreSQL 连接池（PCB_TEST_POSTGRES_URL 或 Testcontainers）")
                .isInstanceOf(com.zaxxer.hikari.HikariDataSource.class);
        holder = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    void stopHolder() {
        if (holder != null) {
            holder.shutdownNow();
        }
    }

    @Test
    void exhaustedPoolReturnsControlled503() throws Exception {
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> hold = occupyOnlyConnection(occupied, release);

        assertThat(occupied.await(10, TimeUnit.SECONDS))
                .as("占位事务应在 10s 内拿到连接")
                .isTrue();

        try {
            mockMvc.perform(get("/api/v1/probe/pool"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value(503))
                    .andExpect(jsonPath("$.data").doesNotExist())
                    .andExpect(jsonPath("$.details.errorKey").value(ErrorKey.SERVICE_UNAVAILABLE.name()))
                    .andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(jsonPath("$.timestamp").isNotEmpty());
        } finally {
            release.countDown();
            hold.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void poolRecoversAfterSaturation() throws Exception {
        // Q-03：「请求恢复后服务继续可用」——饱和是暂时的，连接归还后必须立刻能服务。
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> hold = occupyOnlyConnection(occupied, release);
        assertThat(occupied.await(10, TimeUnit.SECONDS)).isTrue();

        mockMvc.perform(get("/api/v1/probe/pool")).andExpect(status().isServiceUnavailable());

        release.countDown();
        hold.get(10, TimeUnit.SECONDS);

        mockMvc.perform(get("/api/v1/probe/pool"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("ok"));
    }

    @Test
    void saturatedPoolNeverHangsAndNeverFailsWith500() throws Exception {
        // 池只有 1 条连接、连打 12 个请求：每个请求都必须有结论，且结论只能是 503。
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> hold = occupyOnlyConnection(occupied, release);
        assertThat(occupied.await(10, TimeUnit.SECONDS)).isTrue();

        List<Integer> statuses = new ArrayList<>();
        try {
            for (int i = 0; i < 12; i++) {
                statuses.add(mockMvc.perform(get("/api/v1/probe/pool")).andReturn().getResponse().getStatus());
            }
        } finally {
            release.countDown();
            hold.get(10, TimeUnit.SECONDS);
        }

        assertThat(statuses)
                .as("池饱和时每个请求都必须拿到受控 503，不能出现 500 或挂起")
                .hasSize(12)
                .containsOnly(503);
    }

    @Test
    void transactionStartFailureMapsTo503() throws Exception {
        // 生产里「拿不到事务连接」由 Spring 抛 CannotCreateTransactionException。
        mockMvc.perform(get("/api/v1/probe/capacity?kind=transaction"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.details.errorKey").value(ErrorKey.SERVICE_UNAVAILABLE.name()));
    }

    @Test
    void statementTimeoutMapsTo503() throws Exception {
        // 语句超时（default-statement-timeout）在 Spring 侧是 QueryTimeoutException。
        mockMvc.perform(get("/api/v1/probe/capacity?kind=timeout"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.details.errorKey").value(ErrorKey.SERVICE_UNAVAILABLE.name()));
    }

    @Test
    void constraintViolationIsNotMaskedAs503() throws Exception {
        // 反向断言：唯一键冲突是数据问题，不是容量问题。把它伪装成 503 会让客户端
        // 用同一份非法数据无限重试，真正的缺陷永远浮不出来。
        mockMvc.perform(get("/api/v1/probe/capacity?kind=constraint"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.details.errorKey").value(ErrorKey.INTERNAL_ERROR.name()));
    }

    private Future<?> occupyOnlyConnection(CountDownLatch occupied, CountDownLatch release) {
        return holder.submit(() -> {
            // 拿住池里唯一那条连接，并且**不提交**：事务未结束，连接不会归还。
            try (Connection connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try (var statement = connection.createStatement()) {
                    statement.execute("select 1");
                }
                occupied.countDown();
                release.await(15, TimeUnit.SECONDS);
                connection.rollback();
            }
            return null;
        });
    }

    /**
     * 本次测试专用的容量探针。只挂在 {@code /api/v1/probe/**} 下，
     * 复用 {@link HttpProbeSecurityConfiguration} 的放行规则，不引入新的安全配置。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class CapacityProbeConfiguration {

        @Bean
        CapacityProbeController capacityProbeController(JdbcTemplate jdbcTemplate) {
            return new CapacityProbeController(jdbcTemplate);
        }
    }

    @RestController
    @RequestMapping("/api/v1/probe")
    static class CapacityProbeController {

        private final JdbcTemplate jdbcTemplate;

        CapacityProbeController(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        /** 真的去数据库取连接：池耗尽时抛 CannotGetJdbcConnectionException。 */
        @GetMapping("/pool")
        public ApiResponse<String> pool() {
            Integer value = jdbcTemplate.queryForObject("select 1", Integer.class);
            return ApiResponse.success(value == null ? "none" : "ok");
        }

        /** 直接抛容量类异常，验证映射不依赖池的时序。 */
        @GetMapping("/capacity")
        public ApiResponse<String> capacity(@RequestParam String kind) {
            switch (kind) {
                case "transaction" -> throw new CannotCreateTransactionException("pool exhausted (test)");
                case "timeout" -> throw new QueryTimeoutException("statement timeout (test)");
                default -> throw new DuplicateKeyException("duplicate key (test)");
            }
        }
    }
}
