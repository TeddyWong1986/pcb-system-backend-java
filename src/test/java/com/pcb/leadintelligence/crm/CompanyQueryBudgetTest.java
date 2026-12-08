package com.pcb.leadintelligence.crm;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import com.pcb.leadintelligence.auth.mapper.OwnerAccountMapper;
import com.pcb.leadintelligence.platform.persistence.TestPostgres;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J06 查询预算证据（Q-31：查询次数与行数无关）。
 *
 * <p>用 MyBatis {@link Interceptor} 统计一次列表请求实际发出的 SELECT 条数，
 * 对 1/20/100 行三种规模断言恒为 4：分页页查询（含联系人内联聚合子查询）、
 * 统计聚合、归档计数、JWT 过滤器加载 Owner——不随行数增长
 * （契约 §4.2 预算最多 4 条业务 SELECT）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(CompanyQueryBudgetTest.SelectCounterConfig.class)
class CompanyQueryBudgetTest {

    private static final String DB_NAME = "pcb_j06_budget_" + System.nanoTime();
    private static final String OWNER_EMAIL = "owner-budget@example.invalid";
    private static final String OWNER_PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    /** 一次列表请求的 SELECT 条数（契约上限 4，实测恒为 4：3 条公司查询 + 1 条 Owner 加载）。 */
    private static final int EXPECTED_SELECTS = 4;

    static final AtomicInteger selectCount = new AtomicInteger();

    @BeforeAll
    static void createDatabase() throws Exception {
        TestPostgres.startOnce();
        TestPostgres.createDatabase(DB_NAME);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> TestPostgres.urlFor(DB_NAME));
        registry.add("spring.datasource.username", TestPostgres::username);
        registry.add("spring.datasource.password", TestPostgres::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.auth.cookies.secure", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OwnerAccountMapper accountMapper;

    @Autowired
    private CompanyMapper companyMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        companyMapper.delete(null);
        accountMapper.delete(null);
        selectCount.set(0);
    }

    @Test
    void oneRowListUsesFixedQueryBudget() throws Exception {
        assertThat(listSelectCount(1)).isEqualTo(EXPECTED_SELECTS);
    }

    @Test
    void twentyRowListUsesFixedQueryBudget() throws Exception {
        assertThat(listSelectCount(20)).isEqualTo(EXPECTED_SELECTS);
    }

    @Test
    void hundredRowListUsesFixedQueryBudget() throws Exception {
        assertThat(listSelectCount(100)).isEqualTo(EXPECTED_SELECTS);
    }

    /** 播种 {@code rows} 行公司（直接走 Mapper，不经 HTTP），发起一次 size=rows 的列表请求并统计 SELECT。 */
    private int listSelectCount(int rows) throws Exception {
        long ownerId = seedOwner();
        for (int i = 0; i < rows; i++) {
            Company company = new Company();
            company.setId(IdWorker.getId());
            company.setOwnerId(ownerId);
            company.setCompanyName("Budget Co " + i);
            company.setDomain("budget" + i + ".example");
            company.setCountryCode("DE");
            company.setLeadGrade(i % 4 == 0 ? "A" : "B");
            company.setState("active");
            company.setVersion(0L);
            company.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
            company.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
            companyMapper.insert(company);
        }
        String token = login();
        int before = selectCount.get();
        MvcResult result = mockMvc.perform(get("/api/v1/companies?page=1&size=" + rows)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(data.path("records").size()).isEqualTo(rows);
        assertThat(data.path("stats").path("total").asLong()).isEqualTo(rows);
        return selectCount.get() - before;
    }

    private long seedOwner() {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(OWNER_EMAIL);
        account.setNormalizedEmail(OWNER_EMAIL);
        account.setDisplayName("owner-budget");
        account.setPasswordHash(passwordEncoder.encode(OWNER_PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        return id;
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + OWNER_EMAIL + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("accessToken").asText();
    }

    /** 注册 SELECT 计数拦截器（MyBatis-Plus 会把所有 {@link Interceptor} Bean 装入 SqlSessionFactory）。 */
    @org.springframework.boot.test.context.TestConfiguration
    static class SelectCounterConfig {

        @org.springframework.context.annotation.Bean
        Interceptor selectCounterInterceptor() {
            return new SelectCountingInterceptor();
        }
    }

    @Intercepts({
            @Signature(type = StatementHandler.class, method = "prepare",
                    args = {Connection.class, Integer.class})
    })
    static final class SelectCountingInterceptor implements Interceptor {

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            try {
                MetaObject metaObject = SystemMetaObject.forObject(invocation.getTarget());
                Object sqlObject = metaObject.getValue("delegate.boundSql.sql");
                if (sqlObject instanceof String sql && sql.trim().toUpperCase().startsWith("SELECT")) {
                    selectCount.incrementAndGet();
                }
            } catch (RuntimeException ignored) {
                // 无法读取 SQL 的语句不参与计数。
            }
            return invocation.proceed();
        }

        @Override
        public Object plugin(Object target) {
            return Plugin.wrap(target, this);
        }

        @Override
        public void setProperties(Properties properties) {
            // no-op
        }
    }
}
