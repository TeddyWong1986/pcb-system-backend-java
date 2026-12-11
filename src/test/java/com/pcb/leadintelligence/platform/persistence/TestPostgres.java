package com.pcb.leadintelligence.platform.persistence;

import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 测试用 PostgreSQL 供给：优先使用外部实例（环境变量 {@code PCB_TEST_POSTGRES_URL} 或
 * {@code -Dpcb.test.postgres.url}），否则启动 Testcontainers 容器（CI 环境）。两种来源都提供真实 PostgreSQL 16。
 * 环境变量优先，避免 PowerShell 传参时 {@code -D} 值被截断。
 *
 * <p>公开可见性：跨包测试类（如 {@code platform.web} 的连接预算测试）也要用它，
 * 而 J04 的连接预算证据必须建立在真实 PostgreSQL 上。
 */
public final class TestPostgres {

    private static final String EXTERNAL_URL =
            firstNonBlank(System.getenv("PCB_TEST_POSTGRES_URL"), System.getProperty("pcb.test.postgres.url"));
    private static final String EXTERNAL_USER =
            firstNonBlank(System.getenv("PCB_TEST_POSTGRES_USER"), System.getProperty("pcb.test.postgres.user"));
    private static final String EXTERNAL_PASSWORD =
            firstNonBlank(System.getenv("PCB_TEST_POSTGRES_PASSWORD"), System.getProperty("pcb.test.postgres.password"));

    static PostgreSQLContainer<?> container;
    /** 公开可见：跨包测试需要从 JDBC URL 解析 host/port（见 RecoveryDrillIntegrationTest）。 */
    public static String jdbcUrl;
    static String username;
    static String password;

    private static boolean started;

    private TestPostgres() {
    }

    @BeforeAll
    static void start() throws SQLException {
        startOnce();
    }

    /**
     * 幂等启动：{@code @DynamicPropertySource} 与 {@code @BeforeAll} 都会调到这里，
     * 重复启动会白白再起一个容器。
     */
    public static synchronized void startOnce() throws SQLException {
        if (started) {
            return;
        }
        if (EXTERNAL_URL != null && !EXTERNAL_URL.isBlank()) {
            jdbcUrl = EXTERNAL_URL;
            username = EXTERNAL_USER;
            password = EXTERNAL_PASSWORD;
            started = true;
            return;
        }
        container = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("pcb_j03")
                .withUsername("pcb")
                .withPassword("pcb");
        container.start();
        jdbcUrl = container.getJdbcUrl();
        username = container.getUsername();
        password = container.getPassword();
        started = true;
    }

    /**
     * 创建隔离数据库。容器与外部两种模式都要建：容器模式自带的是 {@code pcb_j03}，
     * 而按用例隔离的库（{@code pcb_j03_idem_&lt;ns&gt;} 等）仍需 CREATE，否则 Flyway 连库即报
     * {@code FATAL: database "..." does not exist}。
     *
     * <p>DROP/CREATE DATABASE 不能连到目标库本身，改连维护库 postgres；容器模式下
     * {@code pcb} 同样是超级用户，语句一致。
     */
    public static void createDatabase(String databaseName) throws SQLException {
        // DROP/CREATE DATABASE 不能连到目标库本身，改连维护库 postgres。
        String adminUrl = jdbcUrl.substring(0, jdbcUrl.lastIndexOf('/') + 1) + "postgres";
        try (Connection connection = DriverManager.getConnection(adminUrl, username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + databaseName);
            statement.execute("CREATE DATABASE " + databaseName);
        }
    }

    public static String urlFor(String databaseName) {
        String base = jdbcUrl.contains("?")
                ? jdbcUrl.substring(0, jdbcUrl.indexOf('?'))
                : jdbcUrl;
        return base.substring(0, base.lastIndexOf('/') + 1) + databaseName;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    public static String username() {
        return username;
    }

    public static String password() {
        return password;
    }
}
