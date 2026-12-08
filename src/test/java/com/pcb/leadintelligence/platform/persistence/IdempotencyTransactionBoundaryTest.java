package com.pcb.leadintelligence.platform.persistence;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Q-09 幂等与事务：同键同体重放、同键异体 409、并发 IN_PROGRESS 或重放、
 * 失败回滚不留半写、跨 Owner 隔离，以及版本冲突并发（STALE_VERSION）。
 *
 * <p>每个用例使用独立域名，避免共享数据库下的用例间相互污染；
 * 断言一律按域名过滤计数。
 *
 * <p>运行方式同 {@link FlywayMigrationPostgresTest}：外部 PostgreSQL 实例或 Testcontainers。
 */
@SpringBootTest
class IdempotencyTransactionBoundaryTest {

    private static final String DB_NAME = "pcb_j03_idem_" + System.nanoTime();
    private static final String METHOD = "POST";
    private static final String PATH = "/api/v1/companies";

    @Autowired
    private CompanyWriteService companyWriteService;

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.start();
        TestPostgres.createDatabase(DB_NAME);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Test
    void sameKeySameBodyReplaysStoredCompanyId() throws Exception {
        Long first = createCompany(1L, "key-1", "replay.com", "{\"name\":\"acme\",\"domain\":\"replay.com\"}");
        Long replay = createCompany(1L, "key-1", "replay.com", "{\"name\":\"acme\",\"domain\":\"replay.com\"}");

        assertThat(replay).isEqualTo(first);
        assertThat(countCompanies(1L, "replay.com")).isEqualTo(1);
        assertThat(countIdempotency(1L, "key-1")).isEqualTo(1);
    }

    @Test
    void sameKeyDifferentBodyConflictsWith409() throws Exception {
        createCompany(1L, "key-2", "conflict.com", "{\"name\":\"acme\",\"domain\":\"conflict.com\"}");
        assertThatThrownBy(() -> createCompany(1L, "key-2", "conflict.com",
                "{\"name\":\"acme\",\"domain\":\"other.com\"}"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorKey())
                .isEqualTo(ErrorKey.IDEMPOTENCY_CONFLICT);
        assertThat(countCompanies(1L, "conflict.com")).isEqualTo(1);
    }

    @Test
    void concurrentSameKeySameBodyNeverDoubleWrites() throws Exception {
        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return createCompany(1L, "key-concurrent", "concurrent.com",
                        "{\"name\":\"acme\",\"domain\":\"concurrent.com\"}");
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        pool.shutdown();

        List<Long> results = new ArrayList<>();
        List<BusinessException> inProgress = new ArrayList<>();
        for (Future<Long> future : futures) {
            try {
                results.add(future.get(30, TimeUnit.SECONDS));
            } catch (Exception e) {
                Throwable cause = (e.getCause() instanceof BusinessException be) ? be : e;
                if (cause instanceof BusinessException ex && ex.errorKey() == ErrorKey.IDEMPOTENCY_IN_PROGRESS) {
                    inProgress.add(ex);
                } else {
                    throw new AssertionError("意外的失败", cause);
                }
            }
        }
        // 并发同键同体：要么一写一 IN_PROGRESS，要么先后完成、后者重放同一结果——
        // 两种都合法，唯一硬约束是不得双写。
        assertThat(new HashSet<>(results)).hasSize(1);
        assertThat(countCompanies(1L, "concurrent.com")).isEqualTo(1);
        assertThat(results).allSatisfy(id -> assertThat(id).isNotNull());
    }

    @Test
    void failedActionRollsBackBusinessAndIdempotencyWithoutHalfWrite() throws Exception {
        assertThatThrownBy(() -> companyWriteService.createIdempotent(1L, "key-fail", METHOD, PATH,
                "{\"name\":\"acme\",\"domain\":\"rollback.com\"}", () -> {
                    Company company = new Company();
                    company.setCompanyName("acme");
                    company.setDomain("rollback.com");
                    throw new IllegalStateException("simulated SMTP/business failure");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(countCompanies(1L, "rollback.com")).isZero();
        assertThat(countIdempotency(1L, "key-fail"))
                .describedAs("FAILED 记录允许同键同体重试")
                .isEqualTo(1);

        // 失败事务无半写：同键同体重试应成功执行。
        Long created = createCompany(1L, "key-fail", "rollback.com", "{\"name\":\"acme\",\"domain\":\"rollback.com\"}");
        assertThat(created).isNotNull();
        assertThat(countCompanies(1L, "rollback.com")).isEqualTo(1);
    }

    @Test
    void sameKeyIsolatedAcrossOwners() throws Exception {
        Long ownerA = createCompany(1L, "shared-key", "owner-a.com", "{\"name\":\"acme\",\"domain\":\"owner-a.com\"}");
        Long ownerB = createCompany(2L, "shared-key", "owner-b.com", "{\"name\":\"beta\",\"domain\":\"owner-b.com\"}");

        assertThat(ownerA).isNotNull();
        assertThat(ownerB).isNotNull();
        assertThat(ownerA).isNotEqualTo(ownerB);
        assertThat(countCompanies(1L, "owner-a.com")).isEqualTo(1);
        assertThat(countCompanies(2L, "owner-b.com")).isEqualTo(1);
    }

    @Test
    void concurrentEditsOnlyOneVersionWinsOtherGetsStaleVersion() throws Exception {
        Long id = createCompany(1L, "key-version", "version.com", "{\"name\":\"acme\",\"domain\":\"version.com\"}");
        long version = companyVersion(id);

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        final long expectedVersion = version;
        for (int i = 0; i < threads; i++) {
            final String city = i == 0 ? "Shenzhen" : "Suzhou";
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                companyWriteService.updateWithVersion(1L, id, expectedVersion, company -> {
                    company.setCity(city);
                    company.setState("active");
                });
                return null;
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        pool.shutdown();

        int successes = 0;
        int stale = 0;
        for (Future<?> future : futures) {
            try {
                future.get(30, TimeUnit.SECONDS);
                successes++;
            } catch (Exception e) {
                assertThat(e.getCause())
                        .isInstanceOf(BusinessException.class)
                        .extracting(ex -> ((BusinessException) ex).errorKey())
                        .isEqualTo(ErrorKey.STALE_VERSION);
                stale++;
            }
        }
        assertThat(successes).isEqualTo(1);
        assertThat(stale).isEqualTo(threads - 1);
        assertThat(companyVersion(id)).isEqualTo(version + 1);
    }

    @Test
    void crossOwnerUpdateIsNotFound() {
        Long id = createCompany(1L, "key-x", "cross.com", "{\"name\":\"acme\",\"domain\":\"cross.com\"}");
        assertThatThrownBy(() -> companyWriteService.updateWithVersion(2L, id, 0L, company -> {
        }))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorKey())
                .isEqualTo(ErrorKey.NOT_FOUND);
    }

    @Test
    void archivedFlagSurvivesSoftArchive() throws Exception {
        Long id = createCompany(1L, "key-archive", "archive.com", "{\"name\":\"acme\",\"domain\":\"archive.com\"}");
        exec("UPDATE companies SET archived_at = now(), archived_reason = 'merged', state = 'archived' WHERE id = " + id);
        assertThat(queryLong("SELECT COUNT(*) FROM companies WHERE id = " + id + " AND archived_at IS NOT NULL"))
                .isEqualTo(1L);
    }

    // ---- helpers ----------------------------------------------------------

    private Long createCompany(long ownerId, String key, String domain, String body) {
        return companyWriteService.createIdempotent(ownerId, key, METHOD, PATH, body, () -> {
            Company company = new Company();
            company.setCompanyName("acme");
            company.setDomain(domain);
            return company;
        });
    }

    private long countCompanies(long ownerId, String domain) throws Exception {
        return queryLong("SELECT COUNT(*) FROM companies WHERE owner_id = " + ownerId
                + " AND domain = '" + domain + "'");
    }

    private long countIdempotency(long ownerId, String key) throws Exception {
        return queryLong("SELECT COUNT(*) FROM idempotency_records WHERE owner_id = " + ownerId
                + " AND idempotency_key = '" + key + "'");
    }

    private long companyVersion(long id) throws Exception {
        return queryLong("SELECT version FROM companies WHERE id = " + id);
    }

    private long queryLong(String sql) throws Exception {
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void exec(String sql) throws Exception {
        try (Connection connection = connection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(TestPostgres.urlFor(DB_NAME), TestPostgres.username(), TestPostgres.password());
    }
}
