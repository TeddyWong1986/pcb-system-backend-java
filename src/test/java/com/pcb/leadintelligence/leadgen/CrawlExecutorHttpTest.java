package com.pcb.leadintelligence.leadgen;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.execution.CrawlExecutor;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.service.CrawlTaskService;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxPublisher;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaZKBroker;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * J11 采集执行器端到端（API-07.03 执行面）：真实 {@link HttpCrawlExecutor} 打仿真上游，
 * 原始记录落 raw_data、采集日志落 crawl_task_logs、CRM 零写入（采集进程不直接写 CRM）。
 *
 * <p>仿真上游用 JDK 内置 HttpServer 起一个确定性 REST 夹具（本轮无真实供应商授权；
 * 真实来源按许可及账号实际状态另行记录）。断言：
 * <ul>
 *   <li>采集结果全部进 raw_data，payload 保留供应商原文；</li>
 *   <li>重复执行同一任务（外部重投）不产生第二条原始记录（uk(task_id, provider_record_id)）；</li>
 *   <li>零结果是 COMPLETED 而不是 FAILED；</li>
 *   <li>companies 表零行：采集链路不碰 CRM。</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "app.role=worker",
        "spring.kafka.listener.auto-startup=false",
        "app.messaging.outbox.pollInterval=3600s",
        "app.messaging.job.pollInterval=3600s"
})
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CrawlExecutorHttpTest {

    private static final String DB_NAME = "pcb_j11_exec";

    private static EmbeddedKafkaBroker broker;
    private static HttpServer upstream;

    @Autowired
    private CrawlTaskService crawlTaskService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private CrawlTaskMapper taskMapper;

    @Autowired
    private CrawlExecutor executor;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
        broker = new EmbeddedKafkaZKBroker(1, false, 1,
                EventContract.TOPIC_CRAWL_COMMAND, EventContract.TOPIC_CRAWL_RESULT);
        broker.afterPropertiesSet();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/search", new StubUpstream());
        upstream.setExecutor(null);
        upstream.start();
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.kafka.bootstrap-servers", broker::getBrokersAsString);
        registry.add("app.crawl.mock-upstream-url", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }

    @BeforeAll
    void seedOwner() throws Exception {
        long ownerId = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits());
        try (Connection connection = DriverManager.getConnection(
                TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (id, owner_id, email, normalized_email, display_name, "
                    + "password_hash, role, state, created_at) VALUES ("
                    + ownerId + ", " + ownerId + ", 'exec-owner@example.com', 'exec-owner@example.com', "
                    + "'Exec Owner', 'x', 'OWNER', 'active', now())");
        }
    }

    @AfterEach
    void cleanTables() {
        jdbc.execute("TRUNCATE crawl_task_results, crawl_task_logs, raw_data, crawl_tasks, "
                + "outbox_events, consumer_inbox, dead_letter_events RESTART IDENTITY CASCADE");
    }

    @AfterAll
    static void stopInfrastructure() throws Exception {
        if (upstream != null) {
            upstream.stop(0);
        }
        if (broker != null) {
            broker.destroy();
        }
    }

    @Test
    void crawlWritesRawDataAndLogsWithoutTouchingCrm() throws Exception {
        CrawlTask task = crawlTaskService.create(ownerId(), request(3), "trace-exec");

        assertThat(outboxPublisher.dispatchOnce()).isEqualTo(1);
        awaitUntil("command listener marks task due", () -> isDue(task.getId()));
        assertThat(crawlTaskService.tickOnce()).isEqualTo(1);

        CrawlTask stored = taskMapper.findById(task.getId());
        assertThat(stored.getStatus()).isEqualTo("COMPLETED");

        // 原始记录：采集结果的权威副本，payload 保留供应商原文。
        assertThat(rawCount()).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM raw_data WHERE license_basis = 'SIMULATED_PROVIDER' AND payload->>'companyName' IS NOT NULL",
                Integer.class)).isEqualTo(3);
        // 采集日志：开始与完成两行（脱敏：只写状态与计数）。
        assertThat(logCount()).isEqualTo(2);

        // 采集进程不直接写 CRM：导入动作才推进 companies。
        assertThat(companyCount()).isZero();
    }

    @Test
    void duplicateExecutionKeepsSingleRawRecordPerProviderRecord() throws Exception {
        CrawlTask task = crawlTaskService.create(ownerId(), request(3), "trace-dup-exec");
        assertThat(outboxPublisher.dispatchOnce()).isEqualTo(1);
        awaitUntil("command listener marks task due", () -> isDue(task.getId()));
        assertThat(crawlTaskService.tickOnce()).isEqualTo(1);
        assertThat(rawCount()).isEqualTo(3);

        // 外部重投同一任务：执行器再跑一次，uk(task_id, provider_record_id) 拦住重复原始记录。
        executor.execute(taskMapper.findById(task.getId()));
        assertThat(rawCount()).isEqualTo(3);
    }

    @Test
    void zeroResultsIsCompletedNotFailed() throws Exception {
        StubUpstream.recordsPerPage.set(0);
        CrawlTask task = crawlTaskService.create(ownerId(), request(3), "trace-zero");
        assertThat(outboxPublisher.dispatchOnce()).isEqualTo(1);
        awaitUntil("command listener marks task due", () -> isDue(task.getId()));
        assertThat(crawlTaskService.tickOnce()).isEqualTo(1);

        assertThat(taskMapper.findById(task.getId()).getStatus()).isEqualTo("COMPLETED");
        assertThat(rawCount()).isZero();
        assertThat(companyCount()).isZero();
        StubUpstream.recordsPerPage.set(3);
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private long ownerId() {
        return jdbc.queryForObject("SELECT id FROM users WHERE email='exec-owner@example.com'", Long.class);
    }

    private CrawlTaskService.CreateCrawlTaskRequest request(int maxAttempts) {
        return new CrawlTaskService.CreateCrawlTaskRequest(
                "exec-" + System.nanoTime(), "WEBSITE", "pcb manufacturer", "CN", null, maxAttempts);
    }

    private boolean isDue(long taskId) {
        CrawlTask task = taskMapper.findById(taskId);
        return task != null && task.getDueAt() != null
                && !task.getDueAt().isAfter(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
    }

    private int rawCount() {
        return jdbc.queryForObject("SELECT count(*) FROM raw_data", Integer.class);
    }

    private int logCount() {
        return jdbc.queryForObject("SELECT count(*) FROM crawl_task_logs", Integer.class);
    }

    private int companyCount() {
        return jdbc.queryForObject("SELECT count(*) FROM companies", Integer.class);
    }

    private void awaitUntil(String what, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("等待超时: " + what);
            }
            Thread.sleep(50);
        }
    }

    /** 确定性仿真上游：/search 返回 N 条合成记录（同一响应永远同一内容，可重复验证幂等）。 */
    static final class StubUpstream implements HttpHandler {

        static final AtomicInteger recordsPerPage = new AtomicInteger(3);

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            int count = recordsPerPage.get();
            StringBuilder body = new StringBuilder("{\"provider\":\"mock\",\"records\":[");
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    body.append(',');
                }
                body.append("{\"provider\":\"mock\",\"sourceType\":\"WEBSITE\",")
                        .append("\"providerRecordId\":\"mock-pcb-CN-").append(i).append("\",")
                        .append("\"companyName\":\"Stub Co ").append(i + 1).append("\",")
                        .append("\"website\":\"https://stub").append(i + 1).append(".example.com\",")
                        .append("\"email\":\"sales").append(i + 1).append("@stub").append(i + 1).append(".example.com\",")
                        .append("\"industry\":\"PCB Manufacturing\",")
                        .append("\"companyType\":\"Manufacturer\",")
                        .append("\"region\":\"Guangdong\",")
                        .append("\"countryCode\":\"CN\",")
                        .append("\"sourceUrl\":\"https://stub").append(i + 1).append(".example.com/about\"}");
            }
            body.append("]}");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }
    }
}
