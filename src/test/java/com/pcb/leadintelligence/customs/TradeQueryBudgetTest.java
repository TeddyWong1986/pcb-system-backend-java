package com.pcb.leadintelligence.customs;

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
import org.springframework.jdbc.core.JdbcTemplate;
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
 * J20 交易列表查询预算（Q-31）：SELECT 条数与返回行数无关。
 *
 * <p>交易列表固定 2 条业务 SELECT（分页 + 聚合统计），加 1 条 JWT 过滤器的 Owner 加载 = 3；
 * 公司交易 Tab 固定 5 条业务 SELECT（公司存在性 + 分页 + 统计聚合 + 按币种汇总 + 公司汇总），
 * 同样加 1 条 Owner 加载 = 6。1/20/100 行实测值必须完全一致。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(TradeQueryBudgetTest.SelectCounterConfig.class)
class TradeQueryBudgetTest {

    private static final String DB_NAME = "pcb_j20_budget_" + System.nanoTime();
    private static final String OWNER_EMAIL = "trade-budget@example.invalid";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String CSRF_VALUE = "test-csrf-token-value-0123456789";

    /** 交易列表：分页 + 聚合 + Owner 加载。 */
    private static final int LIST_SELECTS = 3;
    /** 公司交易 Tab：公司校验 + 分页 + 统计 + 币种汇总 + 公司汇总 + Owner 加载。 */
    private static final int COMPANY_TAB_SELECTS = 6;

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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetState() {
        jdbcTemplate.update("DELETE FROM trade_records");
        jdbcTemplate.update("DELETE FROM companies");
        accountMapper.delete(null);
        selectCount.set(0);
    }

    @Test
    void tradeListUsesFixedQueryBudget() throws Exception {
        assertThat(listSelectCount(1)).isEqualTo(LIST_SELECTS);
    }

    @Test
    void tradeListHundredRowsUsesSameBudget() throws Exception {
        assertThat(listSelectCount(100)).isEqualTo(LIST_SELECTS);
    }

    @Test
    void companyTradeTabUsesFixedQueryBudget() throws Exception {
        assertThat(companyTabSelectCount(1)).isEqualTo(COMPANY_TAB_SELECTS);
        assertThat(companyTabSelectCount(100)).isEqualTo(COMPANY_TAB_SELECTS);
    }

    private int listSelectCount(int rows) throws Exception {
        reset();
        long ownerId = seedOwner();
        long companyId = seedCompany(ownerId);
        seedRows(ownerId, companyId, rows);
        String token = login();
        int before = selectCount.get();
        MvcResult result = mockMvc.perform(get("/api/v1/customs/records?page=1&size=" + rows)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(data.path("records").size()).isEqualTo(rows);
        assertThat(data.path("stats").path("total").asLong()).isEqualTo(rows);
        return selectCount.get() - before;
    }

    private int companyTabSelectCount(int rows) throws Exception {
        reset();
        long ownerId = seedOwner();
        long companyId = seedCompany(ownerId);
        seedRows(ownerId, companyId, rows);
        String token = login();
        int before = selectCount.get();
        MvcResult result = mockMvc.perform(get("/api/v1/companies/" + companyId
                                + "/trade-records?page=1&size=" + rows)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(data.path("records").size()).isEqualTo(rows);
        assertThat(data.path("summary").path("total").asLong()).isEqualTo(rows);
        return selectCount.get() - before;
    }

    /** 每个测量点从空库开始（同一测试里会连续测 1 行与 100 行，账号也必须重建）。 */
    private void reset() {
        jdbcTemplate.update("DELETE FROM trade_records");
        jdbcTemplate.update("DELETE FROM companies");
        accountMapper.delete(null);
        selectCount.set(0);
    }

    private void seedRows(long ownerId, long companyId, int rows) {
        for (int i = 0; i < rows; i++) {
            jdbcTemplate.update("INSERT INTO trade_records (id, owner_id, importer, hs_code, hs_version,"
                            + " pcb_relevance, shipment_date, quantity, quantity_unit, value, currency,"
                            + " provider, source_record_id, company_id, linked_by, linked_at, imported_at)"
                            + " VALUES (?, ?, ?, '853400', 'HS2022', 'PCB_HS', DATE '2026-10-15', 100, 'PCS',"
                            + " 100, 'USD', 'CSV_IMPORT', ?, ?, 'IMPORTER_DOMAIN', now(), now())",
                    IdWorker.getId(), ownerId, "Budget Trade " + i, "BUDGET-" + i, companyId);
        }
    }

    private long seedOwner() {
        OwnerAccount account = new OwnerAccount();
        long id = IdWorker.getId();
        account.setId(id);
        account.setOwnerId(id);
        account.setEmail(OWNER_EMAIL);
        account.setNormalizedEmail(OWNER_EMAIL);
        account.setDisplayName("trade-budget");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setRole(OwnerAccount.ROLE_OWNER);
        account.setState(OwnerAccount.STATE_ACTIVE);
        account.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        account.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountMapper.insert(account);
        return id;
    }

    private long seedCompany(long ownerId) {
        Company company = new Company();
        company.setId(IdWorker.getId());
        company.setOwnerId(ownerId);
        company.setCompanyName("Budget Trade Co");
        company.setDomain("budget-trade.example");
        company.setState("active");
        company.setVersion(0L);
        company.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        company.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        companyMapper.insert(company);
        return company.getId();
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new jakarta.servlet.http.Cookie("pcb_csrf", CSRF_VALUE))
                        .header("X-CSRF-Token", CSRF_VALUE)
                        .content("{\"email\":\"" + OWNER_EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("accessToken").asText();
    }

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
