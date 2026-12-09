package com.pcb.leadintelligence.leadgen;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskStatus;
import com.pcb.leadintelligence.leadgen.execution.CrawlExecutor;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.service.CrawlTaskService;
import com.pcb.leadintelligence.platform.messaging.EventCodec;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.inbox.InboxGuard;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxPublisher;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaZKBroker;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * J09 作业运行基座端到端（TEST-PLAN Q-13／Q-14）：Outbox → Kafka → Inbox 去重 → 抢占执行 →
 * 结果回执，全部在真实 PostgreSQL 与嵌入式 Kafka 上跑通，并注入重复投递、取消竞态与失败重试。
 *
 * <p>本机无 Docker：PostgreSQL 指向自备实例（{@code -Dpcb.test.postgres.url}），Kafka 用
 * spring-kafka-test 的嵌入式 broker（真实 broker 进程，不依赖容器）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "app.role=worker",
        "spring.kafka.listener.auto-startup=false",
        // 调度线程不参与本类测试：把轮询间隔拉长，避免与测试线程抢任务。
        "app.messaging.outbox.pollInterval=3600s",
        "app.messaging.job.pollInterval=3600s"
})
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CrawlJobFoundationTest {

    private static final String DB_NAME = "pcb_j09_" + System.nanoTime();

    private static EmbeddedKafkaBroker broker;

    @Autowired
    private CrawlTaskService crawlTaskService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private InboxGuard inboxGuard;

    @Autowired
    private EventCodec codec;

    @Autowired
    private CrawlTaskMapper taskMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaListenerEndpointRegistry listenerRegistry;

    @MockBean
    private CrawlExecutor executor;

    /** 失败注入开关：让下一次执行抛异常（Q-14 失败重试）。 */
    private final AtomicReference<Boolean> failNext = new AtomicReference<>(Boolean.FALSE);

    /** 执行次数计数：证明「只产生一份业务结果」。 */
    private final AtomicInteger executeCalls = new AtomicInteger();

    /**
     * PER_CLASS 生命周期下 Spring 在创建测试实例时就加载上下文，{@code @BeforeAll} 晚于
     * {@code @DynamicPropertySource} 求值，因此 broker 与隔离库都必须在这里（上下文加载前）就绪。
     */
    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
        broker = new EmbeddedKafkaZKBroker(1, false, 1,
                EventContract.TOPIC_CRAWL_COMMAND, EventContract.TOPIC_CRAWL_RESULT);
        broker.afterPropertiesSet();
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.kafka.bootstrap-servers", broker::getBrokersAsString);
    }

    @BeforeAll
    void startListeners() {
        // 手动启动应用自己的监听器（auto-startup=false）：端到端验证 Outbox→Kafka→Inbox 链路。
        listenerRegistry.start();
    }

    @AfterAll
    static void stopInfrastructure() {
        if (broker != null) {
            broker.destroy();
        }
    }

    @AfterAll
    void stopListeners() {
        listenerRegistry.stop();
    }

    @AfterEach
    void cleanTables() {
        jdbc.execute("TRUNCATE raw_data, crawl_task_logs, crawl_task_results, crawl_tasks, outbox_events, consumer_inbox, dead_letter_events");
        executeCalls.set(0);
        failNext.set(Boolean.FALSE);
    }

    private CrawlTaskService.CreateCrawlTaskRequest request(int maxAttempts) {
        return new CrawlTaskService.CreateCrawlTaskRequest("task-" + System.nanoTime(), "LINKEDIN",
                "pcb manufacturer", "US", null, maxAttempts);
    }

    /** 成功执行器：默认成功，可通过 failNext 注入一次失败。 */
    private void stubExecutor() {
        doAnswer(invocation -> {
            executeCalls.incrementAndGet();
            if (failNext.get()) {
                throw new IllegalStateException("injected execution failure");
            }
            return new CrawlExecutor.CrawlOutcome(CrawlTaskStatus.COMPLETED, 10, 8, 1, 1, null);
        }).when(executor).execute(any(CrawlTask.class));
    }

    // ---- Q-13：受理与 Outbox 原子性、投递与去重 ------------------------------

    @Test
    void createPersistsTaskAndCommandEventAtomically() {
        CrawlTask task = crawlTaskService.create(7L, request(5), "trace-create");

        assertThat(task.getStatus()).isEqualTo(CrawlTaskStatus.PENDING);
        assertThat(task.getAttempt()).isZero();
        CrawlTask stored = taskMapper.findById(task.getId());
        assertThat(stored.getStatus()).isEqualTo(CrawlTaskStatus.PENDING);
        // 任务与命令事件同事务：Kafka 未启动也必然落库（Q-13「写入任务时 Kafka 不可用」）。
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE status = 'PENDING' AND topic = '"
                + EventContract.TOPIC_CRAWL_COMMAND + "' AND aggregate_id = " + task.getId())).isEqualTo(1);
    }

    @Test
    void fullLoopPublishesExecutesAndRecordsResultExactlyOnce() throws Exception {
        stubExecutor();
        CrawlTask created = crawlTaskService.create(7L, request(5), "trace-loop");

        // 1) Outbox 发布命令事件（真实 broker）。
        assertThat(outboxPublisher.dispatchOnce()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE status = 'PUBLISHED'")).isEqualTo(1);

        // 2) 消费命令事件：监听器把任务变成可抢占（Inbox 去重在此生效）。
        awaitUntil("command listener marks task due", () -> {
            CrawlTask task = taskMapper.findById(created.getId());
            return task != null && task.getDueAt() != null
                    && !task.getDueAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC));
        });

        // 3) 抢占并执行：任务进入终态，结果事件进 Outbox。
        assertThat(crawlTaskService.tickOnce()).isEqualTo(1);
        assertThat(taskMapper.findById(created.getId()).getStatus()).isEqualTo(CrawlTaskStatus.COMPLETED);
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE topic = '"
                + EventContract.TOPIC_CRAWL_RESULT + "' AND status = 'PENDING'")).isEqualTo(1);

        // 4) 发布结果事件并消费：结果回执落库，且只落一次。
        assertThat(outboxPublisher.dispatchOnce()).isEqualTo(1);
        awaitUntil("result listener records receipt", () -> count(
                "SELECT COUNT(*) FROM crawl_task_results WHERE task_id = " + created.getId()) == 1);
        assertThat(executeCalls.get()).isEqualTo(1);
    }

    @Test
    void duplicateDeliveryRunsBusinessOnce() {
        stubExecutor();
        EventEnvelope envelope = new EventEnvelope(java.util.UUID.randomUUID(), "crawl.result.recorded",
                1, 7L, EventContract.AGGREGATE_CRAWL_TASK, 42L, 1, java.time.Instant.now(), "trace-dup",
                Map.of("taskId", 42L, "attempt", 1));
        AtomicInteger runs = new AtomicInteger();
        InboxGuard.Outcome first = inboxGuard.consume("pcb-api", EventContract.TOPIC_CRAWL_RESULT, 0, 0L,
                envelope, "crawl_result:42:1", runs::incrementAndGet);
        InboxGuard.Outcome second = inboxGuard.consume("pcb-api", EventContract.TOPIC_CRAWL_RESULT, 0, 0L,
                envelope, "crawl_result:42:1", runs::incrementAndGet);

        assertThat(first).isEqualTo(InboxGuard.Outcome.PROCESSED);
        assertThat(second).isEqualTo(InboxGuard.Outcome.DUPLICATE);
        assertThat(runs.get()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM consumer_inbox WHERE status = 'DONE'")).isEqualTo(1);
    }

    @Test
    void supersededBusinessKeySkipsLaterEventId() {
        stubExecutor();
        EventEnvelope first = new EventEnvelope(java.util.UUID.randomUUID(), "crawl.result.recorded", 1, 7L,
                EventContract.AGGREGATE_CRAWL_TASK, 42L, 1, java.time.Instant.now(), "trace-a",
                Map.of("taskId", 42L));
        EventEnvelope later = new EventEnvelope(java.util.UUID.randomUUID(), "crawl.result.recorded", 1, 7L,
                EventContract.AGGREGATE_CRAWL_TASK, 42L, 1, java.time.Instant.now(), "trace-b",
                Map.of("taskId", 42L));
        AtomicInteger runs = new AtomicInteger();
        assertThat(inboxGuard.consume("pcb-api", EventContract.TOPIC_CRAWL_RESULT, 0, 0L, first,
                "crawl_result:42:1", runs::incrementAndGet)).isEqualTo(InboxGuard.Outcome.PROCESSED);
        // 同一业务结果的新 eventId（上游重试生成）：业务键拦住，不重跑。
        assertThat(inboxGuard.consume("pcb-api", EventContract.TOPIC_CRAWL_RESULT, 0, 1L, later,
                "crawl_result:42:1", runs::incrementAndGet)).isEqualTo(InboxGuard.Outcome.SUPERSEDED);
        assertThat(runs.get()).isEqualTo(1);
    }

    // ---- Q-14：取消竞态、失败重试与死信 --------------------------------------

    @Test
    void cancelWinsOverLateCompletion() {
        stubExecutor();
        CrawlTask created = crawlTaskService.create(7L, request(5), "trace-cancel");

        // 取消先落库，随后执行器完成：complete() 的 cancel_requested_at IS NULL 栅栏应拦住。
        assertThat(taskMapper.requestCancel(created.getId(), 7L, OffsetDateTime.now(ZoneOffset.UTC))).isEqualTo(1);
        // 重复取消：幂等，不报错也不改状态。
        assertThat(taskMapper.requestCancel(created.getId(), 7L, OffsetDateTime.now(ZoneOffset.UTC))).isEqualTo(1);

        assertThat(crawlTaskService.tickOnce()).isEqualTo(1);
        CrawlTask stored = taskMapper.findById(created.getId());
        assertThat(stored.getStatus()).isEqualTo(CrawlTaskStatus.CANCELLED);
        assertThat(stored.getTerminalReason()).isEqualTo("CANCEL_REQUESTED");
        // 取消优先意味着没有结果回执（终态不被旧 attempt 的消息覆盖）。
        assertThat(count("SELECT COUNT(*) FROM crawl_task_results WHERE task_id = " + created.getId()))
                .isZero();
    }

    @Test
    void failureRetriesWithBackoffThenDeadLetters() {
        stubExecutor();
        CrawlTask created = crawlTaskService.create(7L, request(2), "trace-fail");

        failNext.set(Boolean.TRUE);
        crawlTaskService.tickOnce();
        CrawlTask afterFirstFailure = taskMapper.findById(created.getId());
        assertThat(afterFirstFailure.getStatus()).isEqualTo(CrawlTaskStatus.PENDING);
        assertThat(afterFirstFailure.getAttempt()).isEqualTo(1);
        assertThat(afterFirstFailure.getLastError()).contains("injected execution failure");
        // 退避：due_at 在未来，不能被立即重抢。
        assertThat(afterFirstFailure.getDueAt()).isAfter(OffsetDateTime.now(ZoneOffset.UTC));

        // 退避到期后第二次失败：attempt 达到 max_attempts → 死信，且死信表可定位。
        failNext.set(Boolean.TRUE);
        jdbc.update("UPDATE crawl_tasks SET due_at = now() WHERE id = ?", created.getId());
        crawlTaskService.tickOnce();
        assertThat(taskMapper.findById(created.getId()).getStatus())
                .isEqualTo(CrawlTaskStatus.DEAD_LETTER);
        assertThat(count("SELECT COUNT(*) FROM dead_letter_events WHERE source_type = 'JOB'"))
                .isEqualTo(1);
    }

    @Test
    void recordResultIsIdempotentPerAttempt() {
        CrawlTask created = crawlTaskService.create(7L, request(5), "trace-result");

        boolean first = crawlTaskService.recordResult(7L, created.getId(), 1, "COMPLETED", 10, 8, 1, 1, null,
                java.util.UUID.randomUUID().toString());
        boolean second = crawlTaskService.recordResult(7L, created.getId(), 1, "COMPLETED", 10, 8, 1, 1, null,
                java.util.UUID.randomUUID().toString());

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(count("SELECT COUNT(*) FROM crawl_task_results WHERE task_id = " + created.getId()))
                .isEqualTo(1);
    }

    // ---- helpers ------------------------------------------------------------

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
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
}
