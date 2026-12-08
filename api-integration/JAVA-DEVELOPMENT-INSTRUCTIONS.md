# Java 开发指令与代码约束

适用于后续实施。直接输入 [Java 任务书](JAVA-IMPLEMENTATION-TASKS.md) 对应的 J 编号，遵循本页的代码约束，按 API 子任务计量。

## 可以直接交给 Java 开发者的指令

> 在 `E:\pcb-system` 实施指定的 `Jxx`，先读取本页、任务/子任务、API 契约、测试计划和 Vue 自检。定位相关 `front-vue/src/api/modules`、页面及现有类型，记录目标路径、Q/V/F 用例、依赖和本次会影响的契约。完成后更新进度记录与 Java 测试报告，给出改动文件、实际执行命令、退出码、通过/失败/未执行、问题和可复现证据。
>
> 使用 Java 21、Spring Boot 3、Spring MVC、Spring Security/JWT、MyBatis-Plus、PostgreSQL、Redis、Kafka 和 Flyway。按业务模块组织一个 Java 工程，API 与 Worker 共享产物。采用短方法、清晰命名、构造注入和显式 DTO 映射。业务校验有明确定义的结果或受控异常，列表先分页再批量读取关联数据。空值语义、数据归属、并发和幂等与本文档一致。
>
> 交付时运行所选任务要求的 JUnit/MockMvc 或真实 HTTP 集成、SQL 与合约测试。涉及 Vue 的变化，再执行对应真实 API 页面流及 Vue 回归；标注客户端 Mock、后端仿真依赖和真实外部服务各自的证据。无法运行的验证记录缺失条件，仍完成可跑的检查并保留未验收状态。

## 模块、技术版本与交付文件

| 范围 | 约束 |
|---|---|
| Web 框架 | 统一使用 Spring MVC Servlet 栈，Spring Security `SecurityFilterChain`，API 文档用 Swagger（Swagger UI + OpenAPI 3）。现有 MyBatis-Plus 是 JDBC 阻塞访问，MVC 可以保持简单的事务边界；Kafka 和 Worker 处理长任务。复评条件见 [部署方案](BACKEND-DEPLOYMENT.md)。 |
| 依赖 | API-01 选择并锁定兼容的 Boot 3.x 补丁与 MyBatis-Plus Boot 3 starter。交付 Maven Wrapper、`--release 21`、一致的构建/运行 JDK 及依赖树。PostgreSQL 和 Redis 按部署版本选型；Kafka 客户端依赖随 Boot BOM 管理并验证 broker 兼容性。 |
| 结构 | 规划 `backend-java/src/main/java`、`src/main/resources/db/migration`、`src/test/java`、`contracts/openapi`、`Dockerfile`。按 auth、crm、leadgen、datacenter、email、followup、analytics、ai、sales、settings 收拢代码。由 Controller 管 HTTP，Service 管用例和事务，Mapper 管数据库。只有新的第二个调用方或明确减少重复时才抽公共接口。 |
| 序列化 | HTTP DTO 与持久层实体分开；明确必填/可空、字符串 ID、UTC 时刻、金额格式。服务端通过认证上下文取得 Owner，查询、批量与导出均携带归属条件。依据 [API 契约](API-CONTRACT.md) 更新 Vue 适配器样本。 |
| 配置和日志 | 正常日志保留请求 ID、状态变化、可排查错误码与必要业务 ID。凭据、令牌、正文、完整个人联系方式和 SQL 参数按敏感性屏蔽。版本和配置需要变更时列明兼容窗口、迁移及回退步骤。 |

## 业务错误与非空判断

- 预期失败用明确的返回分支或带稳定错误码的业务异常。Bean Validation 处理输入格式/必填，Service 判断依赖归属、状态与版本。通过 `@RestControllerAdvice` 和 Spring Security 错误处理器输出统一 HTTP 状态及 JSON 结构。没有记录与列表为空分别使用 404 与空数组，版本冲突用 409，非法输入用 400/422。
- 可恢复外部故障按超时、短时不可用、永久失败和结果未知分流，作业有终态、有限重试和可追溯原因。禁止用 `Error`、`System.exit` 或 kill 处理业务失败。不可预期的请求异常统一映射受控 500，服务端记录一次诊断。必要配置不完整通过启动配置验证、就绪失败或禁用可选能力体现。
- 事务内需要回滚的错误由事务边界处理。依赖 Spring 默认回滚规则时让运行时异常穿过代理，受检异常需要显式回滚配置；若采用业务结果对象，先校验后写入，或明确标记回滚。避免捕获后返回成功造成部分状态提交。处理线程中断要恢复中断标记，Worker 按租约和持久状态退出。
- 校验一次并在边界归一化。必填字符串用 `@NotBlank`；使用 `value == null` / `value != null`、`String.isBlank()`、`isEmpty()` 等直接判断，区分 `null`、空白、空列表和 0。仅按合同允许的字段做 trim 或默认值，密码及邮件正文按原值处理。集合契约为空时返回空集合；单条查找确有两种结果时可在查询接口使用 `Optional`，HTTP DTO 使用明确的可空字段。
- 更新 DTO 对缺字段和显式 `null` 记录不同语义，需要清空的字段以 schema 声明。SQL 条件和更新行为按测试区分缺字段、空白、0、`false` 和显式清空。确认 MyBatis-Plus 的字段更新策略可真正把允许清空的列设为 `NULL`。

## 数据访问与 N+1 约束

1. 先对父实体按索引与稳定顺序分页。列表统计、关联计数可用分组 SQL 或 DTO 投影；需要子项时按当页 ID 集合、Owner 一次批量读取每种关联，按 ID 分组回填。禁止循环内调用 Mapper、逐行调用缓存/远端接口或用 MyBatis 嵌套查询隐式补字段。
2. 对一对多结果先分页 ID 再批量查明细，防止 JOIN 放大导致页行数、总数与统计错误。按查询选择投影列，绑定排序白名单和参数，空 ID 集合直接返回。需要大数据导出时用限量批次/游标式读取和异步作业，别把超大页带进应用内存。
3. 分别测试 1 条、20 条及上限页。Mapper 查询数按端点统计，同一过滤条件与关联类型下，查询次数与行数无关。公司列表建议预算为主查询 1 + COUNT 1 + 关联聚合 1 + 统计 1，共最多 4 条业务 SELECT。JWT 会话验证等基础查询单独报告。实际 SQL 路径在契约冻结时对应标注，证据含查询计数、真实 PostgreSQL 数据和代表性 `EXPLAIN (ANALYZE, BUFFERS)`。
4. 事务只覆盖必要数据库操作。外部 I/O 通过作业和事务 Outbox 执行，消费者按持久化键去重并在提交后确认。Redis 失效时按各功能约定回源或降级。Hikari、总副本连接预算、索引和 SQL 超时用 Q-03/Q-30 数据校准。

## 每项任务交付检查

- 工程能在 Java 21 下按锁定依赖构建；提交范围能对应子任务且已有行为得到回归。对新增/变更接口同时提交契约示例、实际请求/响应样本和错误码及迁移影响。
- 新业务规则要有对应测试证据。列表按 Q-31 提供 N+1 证据，错误和可空语义按 Q-32 检查。涉及外部副作用的用例验证幂等、异常恢复及审计。
- Vue 使用同源真实 API 执行相关用例，保留 Mock 测试。对未上线的功能按契约呈现能力态或对应入口。记录施工范围、设计差异、缺陷、未跑用例和下一步，测试通过状态仅取实际结果。见 [Vue 自检](VUE-SELF-CHECK.md) 与 [台账](PROGRESS.md)。
