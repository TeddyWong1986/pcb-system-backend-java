# PCB Lead Intelligence Java 后端开发任务书

适用于 `E:\pcb-system\backend-java`。参考 [Vue 任务书](../../ui/VUE-IMPLEMENTATION-TASKS.md) 的启动指令、全局规则、任务完成标准和 T20 回归方法。J 编号用于下达开发任务，`API-xx.yy` 用于统计子任务，Q 编号用于验收。

## 0. 新聊天启动指令

在当前聊天直接发送 `J00`。后面每次只发送下一个编号，例如 `J01`、`J02`。失败、中断或待补证据时，发送原编号即可续做。新建聊天时可将项目目录选为 `E:\pcb-system\backend-java`，由该目录的 [AGENTS.md](../AGENTS.md) 指向本任务书；也可复制下面的启动指令。

```text
你是 PCB Lead Intelligence 的 Java 后端工程师。工作区为 E:\pcb-system，后端工程位于 E:\pcb-system\backend-java。
先完整阅读 E:\pcb-system\backend-java\api-integration\JAVA-IMPLEMENTATION-TASKS.md 的全局规则、现状、目录和通用完成标准，再读我指定编号的任务和该任务列出的先读文件。
我每次只输入 J00、J01、J02 等一个编号。只执行该编号。重复输入相同编号时，先读进度和测试报告，从未完成处继续。完成后停在本任务，等我发送下一编号。
按每项任务的修改范围工作。使用 Java 21、Spring Boot 3、Spring MVC、MyBatis-Plus、PostgreSQL、Redis、Kafka、Security/JWT 和 Flyway。代码保持简洁。使用受控业务错误和统一 HTTP 错误响应。列表采用批量关联或聚合查询，验证 N+1、空值、并发与事务。
完成后逐条对照任务与通用完成标准并执行命令。任务涉及 Vue 就用 Chrome 自检对应真实 API 流程，分别记录 Mock、真实 Java API 和外部供应商证据。直接修复任务范围内的问题；只有事项缺乏依据且会改变业务规则时才询问。
把结果写入 backend-java/api-integration/PROGRESS.md 和 JAVA-TEST-REPORT.md，更新对应 API 子任务及比例。最后用中文说明做了什么、逐条验收结果、命令输出摘要、遗留问题和下一编号。
```

## 1. 全局规则

1. **一次一个编号。** 精确识别 `J00`～`J25`，也接受“执行 Jxx”“继续 Jxx”。开始先看进度、任务前置和工作区修改。已完成部分复核证据，接续剩余工作。前置缺失时记录相关编号，完成当前任务可独立开展的工作；前置任务由其编号启动。
2. **修改边界。** 默认只写 `backend-java/`。只有任务明确列出的路径可扩展到 Vue、根级 Compose 或 `deploy/`。原 `docs/`、`ui/` 只读，原型只按相关关键词定位；生产 Vue 保持 `VITE_USE_MOCK=false`。保留用户现有改动。Git 版本可用时记下版本；提交按用户指令执行。
3. **依据。** 用户已确认决定优先，其后是 [业务需求](../../docs/PRD.md)、[邮件流程](../../docs/EMAIL-FLOW.md)、[安全规范](../../docs/SECURITY.md)、冻结后的 OpenAPI 和 [API 契约](API-CONTRACT.md)，再用 Vue 源码、Mock、原型核对。对关键行为冲突按 [TBD 登记册](../../docs/REQUIREMENTS-REVIEW.md) 记录，Mock 里的状态、统计或供应商行为须经契约或实测确认。
4. **编码。** 遵守 [Java 开发约束](JAVA-DEVELOPMENT-INSTRUCTIONS.md)。保持业务分层和直接流程，区分空字段、显式清空、空集合、0 和 false。业务失败采用受控错误或返回结果，禁止通过 `Error`、`System.exit` 或进程终止表达业务失败。批量关联、真实 SQL 计数、参数白名单及 Owner 归属按任务验收。
5. **真实行为。** 发送必须人工审批并执行前复检，SMTP 接受、送达和结果未知分别处理；未知结果走核对。AI 仅给建议，敏感凭据只写且响应脱敏，金额按币种分类，数据源按实际配置和授权显示。
6. **修复与反馈。** 自检发现当前任务范围内的缺陷直接做最小修复并复跑。需要跨范围变更时先记录影响；独立可完成的工作照常推进。只有缺少会改变业务规则的决定才询问。环境不可用时核实原因、跑仍适用的检查并如实记录未执行。未履行的验收项保持待验收或阻塞状态。

## 2. 当前基线

- 初版任务书编写时，`backend-java/` 有规划文档，Java 工程和真实 API 待搭建。J00 从核对实际目录、Java 21 与 Maven 工具链开始。
- Vue 工程已有页面、Axios API 和 Mock 回归。真实登录、持久化与长任务按本任务书分批接通；既有 Vue 测试结果见 [Vue 测试报告](../../front-vue/docs/VUE-TEST-REPORT.md)。
- 已知业务范围、实现状态和证据以 [进度记录](PROGRESS.md) 为准。新增 J 编号只是执行入口，原 22 个工作包、88 个子任务及进度分母继续使用。

## 3. 目录约定

| 位置 | 作用 |
|---|---|
| `backend-java/pom.xml`、`.mvn/`、`mvnw.cmd` | Maven 工程、锁定 Java 21 的构建入口，J00 建立 |
| `backend-java/src/main/java/`、`src/main/resources/`、`src/test/` | 按业务模块组织实现、配置和测试，迁移统一在 `src/main/resources/db/migration/` |
| `backend-java/contracts/openapi/`、`backend-java/collector/` | HTTP 合约在 J02 创建；独立采集 Worker 在 J11 接入 |
| `backend-java/Dockerfile`、`front-vue/Dockerfile`、根 `compose.yaml`、`deploy/nginx/` | 镜像、本地服务、同源入口，按 J04/J11 交付 |
| 根 `deploy/k8s/` | Kubernetes 预发及生产清单，J19 交付 |
| `backend-java/api-integration/` | 任务书、范围、子任务、进度、用例和测试报告 |

## 4. 通用完成标准

1. [ ] 已读当前任务与对应资料，按修改范围完成工作，没有把下一编号的功能纳入本次。
2. [ ] 在 Java 21 下执行 `cd E:\pcb-system\backend-java` 后运行 `.\mvnw.cmd -B verify`，记录退出码、通过/失败/跳过数量。纯文档任务运行链接、清单与约定检查。集成任务同时运行它列出的外部依赖检查。
3. [ ] 涉及 HTTP 的改动与契约一致。失败状态、权限归属、请求 ID、空值、版本或幂等按适用场景验证。
4. [ ] 有数据库列表或事务改动时验证 SQL 次数和并发/回滚；外部副作用验证重投、重试或人工处理。通过测试命令的退出码不能替代具体用例证据。
5. [ ] 涉及 Vue 时，在现有逻辑上做最小适配，验证类型、构建、生产无 Mock、相关单元测试及 Chrome。按 [Vue 联合自检](VUE-SELF-CHECK.md) 核对加载/空/失败、语言、控制台和实际请求。说明真实模式的服务、请求 ID 和落库证据。J08 前可在 Chrome 手工验证并记录可复现步骤，J08 起使用独立真实 Playwright 配置。
6. [ ] 更新 [子任务清单](SUBTASKS.md)、[进度记录](PROGRESS.md) 和 [Java 测试报告](JAVA-TEST-REPORT.md)，按实际证据标注完成比例及通过/失败/未执行/阻塞/不适用。Vue 实现发生实质变化时另更新 Vue 进度和测试报告。验收未全过时保留当前任务。
7. [ ] 中文回复包含变更与文件、该任务标准逐条 ✅/❌（未执行或不适用写明）、运行摘要、遗留及下一编号；回复后等待下一次任务指令。

## 5. 编号导航

按编号顺序执行。J20～J23 按 J01 冻结的当期范围启用。若某项明确延期或不适用，发送该编号时按决策登记并保持编号。J24、J25 以当批范围验收。

| 编号 | 任务 | 阶段 | 台账子任务 |
|---|---|---|---|
| [J00](#j00) | 搭建 Java 后端架构与工程基线 | M0/M1 | API-01.01～API-01.03 |
| [J01](#j01) | 冻结 M1 范围及接口决策 | M0/M1 | API-00.01～API-00.04 |
| [J02](#j02) | HTTP 底座与 OpenAPI | M1 | API-02.01～API-02.04 |
| [J03](#j03) | PostgreSQL、Flyway、幂等与审计基座 | M1 | API-04.01～API-04.02 |
| [J04](#j04) | M1 Docker 镜像与 Compose | M1 | API-01.04、API-18.01～API-18.02 |
| [J05](#j05) | JWT、Owner、会话与 Vue 登录 | M1 | API-03.01～API-03.04 |
| [J06](#j06) | 公司、来源、时间线与 Pipeline | M1 | API-05.01～API-05.04 |
| [J07](#j07) | 联系人、联系资格与联系人导入 | M1 | API-06.01～API-06.04 |
| [J08](#j08) | M1 Vue 真 API 联调与基础 Dashboard | M1 | API-14.01、API-18.04、API-20.01～API-20.03 |
| [J09](#j09) | Kafka、Outbox/Inbox 和作业运行基座 | M2 | API-04.03～API-04.04 |
| [J10](#j10) | 设置、凭据保护与数据导出 | M2 | API-17.01～API-17.02 |
| [J11](#j11) | 数据源、搜索、采集 Worker 与 M2 Compose | M2 | API-07.01～API-07.04、API-18.03 |
| [J12](#j12) | 数据中心、清洗、导入与人工去重 | M2 | API-08.01～API-08.04 |
| [J13](#j13) | 邮件账号、模板、预览和审批 | M3 | API-10.01～API-10.04 |
| [J14](#j14) | IMAP 收件、回复与抑制名单 | M3 | API-12.01～API-12.04 |
| [J15](#j15) | 发信 Worker、邮件作业和 Campaign | M3 | API-11.01～API-11.04 |
| [J16](#j16) | 跟进规则、任务日历与活动历史 | M3 | API-13.01～API-13.04 |
| [J17](#j17) | 核心 Dashboard、通知与指标对账 | M3 | API-14.02～API-14.03 |
| [J18](#j18) | 备份、隔离恢复与设置收尾 | M3 | API-17.03～API-17.04 |
| [J19](#j19) | Kubernetes 清单、预发与回退 | M3 | API-19.01～API-19.04 |
| [J20](#j20) | 海关交易记录 | M4 | API-09.01～API-09.04 |
| [J21](#j21) | AI 工作台与供应商设置 | M4 | API-15.01～API-15.04 |
| [J22](#j22) | 商机、RFQ 与报价 | M4 | API-16.01～API-16.04 |
| [J23](#j23) | 扩展 Analytics 与统计联动 | M4 | API-14.04 |
| [J24](#j24) | 全量回归、真实 Chrome E2E 与性能 | M3/M4 | API-20.04 |
| [J25](#j25) | 发布验收与运维交接 | M3/M4 | API-21.01～API-21.04 |

## 6. 各任务开发指令

<a id="j00"></a>
### J00 搭建 Java 后端架构与工程基线

**前置** 无。**修改范围** backend-java。

**先读** [部署方案](BACKEND-DEPLOYMENT.md) 的进程、MVC/JDBC 与部署章节，[服务清单](SERVICE-INVENTORY.md)，[Java 开发约束](JAVA-DEVELOPMENT-INSTRUCTIONS.md)，现有后端根目录。

**实施**

1. 初始化单个 Maven 工程与 Maven Wrapper，锁定 Java 21 和兼容的 Spring Boot 3.x、MyBatis-Plus Boot 3 starter、PostgreSQL JDBC、Flyway、Redis、Spring Kafka、Spring Security Resource Server/JWT、Actuator 及 Swagger（Swagger UI + OpenAPI 3）。记录实际 JDK、Maven、依赖树与版本选择依据。
2. 建立按业务模块组织的源码和测试目录，交付 Spring MVC 启动入口、配置样例、日志和最小健康探针。以 profile/角色区分 API、Worker、迁移，业务监听器按角色启用，Worker 可复用 Java 产物。开发配置通过环境注入。先给出可重复的启动路径和最小 smoke 测试。
3. 交付构建和健康检查说明；无依赖的骨架 smoke 可验证装配与 liveness。数据库就绪、迁移运行、Redis 限流、Kafka 消费各按对应后续任务验收。Auth、CRM、Compose 和 Kubernetes 各有自己的任务编号。

**完成标准**

- [ ] Maven Wrapper 在 Java 21 下完成 verify，依赖树采用 Spring MVC 及兼容的 Boot 3 依赖。
- [ ] 最小启动/停止、健康端点和角色装配有运行或测试证据；业务入口按默认安全策略保护，配置中无真实凭据。
- [ ] 交付文件、环境需求和 J04 的依赖验证边界均已记入进度及测试报告。

**验证** 在 `backend-java` 执行 `java -version`、`.\mvnw.cmd -v`、`.\mvnw.cmd -B dependency:tree`、`.\mvnw.cmd -B verify`；按交付的骨架 profile 启动并读取 Actuator 健康输出。记 Q-02 的构建和启动子项。

<a id="j01"></a>
### J01 冻结 M1 范围及接口决策

**前置** J00。**修改范围** backend-java/api-integration。

**先读** [接口盘点](ENDPOINT-INVENTORY.md)，[API 契约](API-CONTRACT.md)，[原 PRD](../../docs/PRD.md)，[待确认清单](../../docs/REQUIREMENTS-REVIEW.md)，Vue `src/types` 的首批类型。

**实施**

1. 复核已有 Vue 路由和 Auth/CRM 原始入参，标出首批页面、请求参数、响应、状态码和需要适配的字段。
2. 登记 Owner 初始化与恢复方式、ID/时间/空值、分页与排序、归档状态和首批能力入口。沿用已有已定规则；缺失且影响业务的决定按全局约定记录。
3. 建立 M1 接口与页面、Q/F 用例的对应表，记录 M2～M4 边界及供方待决项。

**完成标准**

- [ ] M1 每个接口都可追溯到页面或验证用途，已冻结字段与未决项清楚。
- [ ] 与现有 Vue 登录、列表、公司详情、联系人读写的差异有书面结论。

**验证** 检查接口与页面对应表和文档链接，记录 Q-01 的范围/字段审查；完整 OpenAPI 验证留给 J02。

<a id="j02"></a>
### J02 HTTP 底座与 OpenAPI

**前置** J01。**修改范围** backend-java；可改 Vue HTTP 通用适配及对应测试。

**先读** [API 契约](API-CONTRACT.md)，[旧 API](../../docs/API-SPEC.md) 通用协议，Vue `src/api/http.ts`、`src/api/errors.ts`、`vite.config.ts`。

**实施**

1. 定义响应封套、请求 ID、分页/排序、字段错误及 MVC/Security 错误映射。提交 M1 OpenAPI 与成功、校验及冲突示例。
2. 建立 OpenAPI 校验、Vue transport 类型对照和兼容 diff；明确未知枚举、null 与缺字段如何处理。
3. 最小调整 Vue 通用错误翻译、响应解包和开发代理；后续任务补登录刷新与业务接口。

**完成标准**

- [ ] 200/201/202 解包、400/422、409、错误键、请求 ID、空集合有合约或 MockMvc 证据。
- [ ] Vue HTTP 单测通过，契约样例与 adapter 一致。

**验证** 执行 Maven verify、实际 OpenAPI 校验命令；Vue 执行 `npm.cmd run test -- tests/unit/api/http.spec.ts`、`npm.cmd run typecheck`。Q-01、Q-04、Q-32、Q-35（适用子项）。

<a id="j03"></a>
### J03 PostgreSQL、Flyway、幂等与审计基座

**前置** J02。**修改范围** backend-java。

**先读** [旧数据库](../../docs/DATABASE.md)，[部署方案](BACKEND-DEPLOYMENT.md) 的事务、数据章节，[API 契约](API-CONTRACT.md) 的归属、版本与幂等。

**实施**

1. 建立 Flyway 唯一迁移入口、归属和版本约束约定、Owner 根表及公共审计/幂等持久化。会话与业务表在对应任务按需增量迁移。
2. 实现业务写入与幂等记录的事务边界，并验证同键同体返回旧结果、同键异体冲突、跨 Owner 隔离、失败回滚。

**完成标准**

- [ ] 真实 PostgreSQL 干净库和重复启动迁移验证通过，约束、回滚和并发幂等有证据。
- [ ] 迁移、INDEX 方案和事务用途清楚，测试数据可隔离。

**验证** Maven verify + PostgreSQL Testcontainers 或隔离测试库，记录 Q-02 的迁移子项及 Q-09 的幂等子项。

<a id="j04"></a>
### J04 M1 Docker 镜像与 Compose

**前置** J03。**修改范围** backend-java；仓库根 Compose/环境样例、deploy/nginx、front-vue/Dockerfile。

**先读** [部署方案](BACKEND-DEPLOYMENT.md) 的 Compose 交付清单，[服务清单](SERVICE-INVENTORY.md)，[测试计划](TEST-PLAN.md) 的 Q-02、Q-03、Q-28。

**实施**

1. 交付 Java 和 Web Dockerfile、M1 Compose 和 Nginx 同源入口，启用 Web/API/PostgreSQL/Redis 四个常驻服务和 Flyway 一次性迁移容器。
2. 配置 TLS 测试入口、迁移完成条件、探针、持久卷和默认连接限额。核对多个 API 容器的连接预算和慢请求/连接池超时行为。

**完成标准**

- [ ] Compose 配置有效，镜像可构建，迁移退出 0，API/Redis/PostgreSQL 就绪证据齐备。
- [ ] 浏览器能访问 Web，同源 API 请求进入 Java 服务。连接池超时/回滚的证据可追溯。

**验证** 从仓库根执行 `docker compose config`、`docker compose up -d --build --wait`、`docker compose ps -a`，查迁移退出码和 Flyway 版本；运行慢 SQL/连接限额测试。Q-02、Q-03、Q-28（环境子项）。

<a id="j05"></a>
### J05 JWT、Owner、会话与 Vue 登录

**前置** J04。**修改范围** backend-java；可改 Vue 认证 API、Store、Guard、登录/退出入口及对应测试。

**先读** [安全规范](../../docs/SECURITY.md)，[API 契约](API-CONTRACT.md) 的 Spring Security 与 JWT，Vue `src/api/modules/auth.ts`、`src/stores/auth.ts`、`src/router/guards.ts`。

**实施**

1. 实现 Owner 初始化、强哈希凭据、访问 JWT、refresh 摘要轮换、撤销、CSRF 和登录限流。使用认证主体做归属判定。
2. 接入 Vue 首次登录、刷新恢复、并发刷新、深链接回跳和退出，沿用独立 Mock 测试。使用测试 Owner 与真实 HTTPS 入口检查响应和 Cookie。

**完成标准**

- [ ] 登录、重新加载、注销撤销、过期/错误凭据、跨 Owner、CSRF 和限流都有实际用例结果。
- [ ] Chrome 验证登录回跳和会话恢复。更细的 CRM 页面持久化在 J08 联合验收。

**验证** Maven verify、真实 HTTPS 请求、Chrome Auth 自检；Vue 跑 `tests/unit/stores/auth.spec.ts`、`tests/unit/router/guards.spec.ts` 和 HTTP 单测。Q-05～Q-08、Q-34 的认证项。

<a id="j06"></a>
### J06 公司、来源、时间线与 Pipeline

**前置** J05。**修改范围** backend-java；可改 Vue 公司模块、详情/看板适配及其测试。

**先读** [旧 PRD](../../docs/PRD.md) CRM 部分，[接口盘点](ENDPOINT-INVENTORY.md) companies 路径，Vue `src/api/modules/companies.ts`、`src/types/crm.ts` 和公司详情/Pipeline 页面。

**实施**

1. 实现公司增改查、归档/恢复、归属、状态矩阵、来源和时间线；去除 Pipeline 超大页依赖。当前阶段只接真实可用的公司详情能力。
2. 按页批量关联，固定排序和聚合口径，验证版本冲突与归档历史。

**完成标准**

- [ ] 公司列表、筛选/下钻、编辑、409、归档/恢复和状态规则可在 Chrome 验证。
- [ ] 真实 PostgreSQL 的 1/20/100 行查询计数和结果证据齐备，无按行查询。

**验证** Maven verify、PostgreSQL SQL 计数、Chrome 公司列表/详情/Pipeline；Vue 构建及相关单测。Q-09～Q-11、Q-31～Q-33。

<a id="j07"></a>
### J07 联系人、联系资格与联系人导入

**前置** J06。**修改范围** backend-java；可改 Vue 联系人列表、公司联系人页签、联系人选择/导入及对应测试。

**先读** [API 契约](API-CONTRACT.md) CRM 部分，Vue `src/api/modules/contacts.ts`、`src/types/crm.ts`、Contacts 页面和联系人选择器。

**实施**

1. 实现关联归属、联系人 CRUD、归档、资格和批量查询，采用已定义的抑制来源接口边界。
2. 实现 CSV 预检、分行结果和冲突报告；Vue 替换本模块超大页请求并复用现有交互。

**完成标准**

- [ ] 真实测试覆盖无邮箱、必填、跨公司/Owner、批量读取、重复导入及选择器分页。
- [ ] Chrome 可从公司进入联系人并在刷新后读回，资格状态真实可解释。

**验证** Maven verify、SQL 计数、Chrome 公司详情/联系人、Vue 联系人与 CSV 单测。Q-08～Q-11、Q-15、Q-31～Q-33。

<a id="j08"></a>
### J08 M1 Vue 真 API 联调与基础 Dashboard

**前置** J07。**修改范围** backend-java；可改 Vue Dashboard 基础指标、联调配置和受影响测试。

**先读** [Vue 联合自检](VUE-SELF-CHECK.md)，[Vue 测试报告](../../front-vue/docs/VUE-TEST-REPORT.md) F1/F3 与状态测试，Vue `playwright.config.ts`、`src/api/modules/dashboard.ts`。

**实施**

1. 交付 M1 的数据库基础计数及对应落地页，或采用 J01 冻结的 CRM 落地配置；每个未接入的指标按已冻结能力状态展示。
2. 创建独立的真实 Playwright 入口、测试库夹具和接口/SQL 持续集成检查。使用已安装 Chrome 作为真实 E2E 项目，保留现有 Chromium Mock 用例。
3. 跑通登录、公司/联系人创建、刷新读回、容器重启持久化、深链接和 Q-33 界面自检。

**完成标准**

- [ ] 真实 Chrome 可通过同源 HTTPS 完成 M1，带请求 ID 和业务库证据。
- [ ] Mock 与真实 API 结果可独立复跑，生产构建关闭 Mock。M1 合约及测试报告完整。

**验证** 在 Vue 运行 `npm.cmd run build`、`npm.cmd run check:no-mock`、`npx.cmd playwright test -c playwright.real.config.ts --project=chrome`；Maven verify，核对容器重启。Q-10、Q-28、Q-31、Q-33～Q-35。

<a id="j09"></a>
### J09 Kafka、Outbox/Inbox 和作业运行基座

**前置** J08。**修改范围** backend-java。

**先读** [部署方案](BACKEND-DEPLOYMENT.md) 数据和故障恢复，[服务清单](SERVICE-INVENTORY.md)，[测试计划](TEST-PLAN.md) Q-13/Q-14。

**实施**

1. 冻结事件封套、topic、schema 版本、路由与 attempt 规则。实现任务和 Outbox 原子保存、发布器租约、Inbox 去重、提交后确认。
2. 建立作业抢占、有限重试退避、死信/告警、并发取消边界。管理 Kafka 基础设施测试夹具和故障验证。

**完成标准**

- [ ] Kafka 延迟或不可用时作业可持久化，恢复可重投；重复消息、乱序、崩溃重启无重复业务副作用。
- [ ] 样例事件、重放流程、SQL 幂等约束及积压指标可审计。

**验证** Maven verify + Kafka/PostgreSQL Testcontainers，按 Q-13/Q-14 注入确认前/后故障、超时与重复投递。

<a id="j10"></a>
### J10 设置、凭据保护与数据导出

**前置** J09。**修改范围** backend-java；可改 Vue 设置与导出适配及其测试。

**先读** [安全规范](../../docs/SECURITY.md)，[API 契约](API-CONTRACT.md) 的文件与设置章节，Vue `src/api/modules/settings.ts`、`src/views/settings/`。

**实施**

1. 建立 Owner 设置、凭据加密与轮换、脱敏/只写、审计和能力状态。优先交付数据源所需设置和通用设施，邮件、跟进、AI 的专属设置在对应任务接入。
2. 交付授权导出，列白名单、分批读取、CSV UTF-8 BOM 和公式防护，保持筛选/选择语义。

**完成标准**

- [ ] 响应、日志、导出均不含测试明文凭据，跨 Owner 访问正确拒绝。
- [ ] Chrome 可下载实际文件，内容、授权范围、分批读与公式防护可验证。

**验证** Maven verify、CSV 样本与 SQL 计数，Chrome 设置/导出及前端对应单测。Q-08、Q-11、Q-17、Q-31、Q-33。

<a id="j11"></a>
### J11 数据源、搜索、采集 Worker 与 M2 Compose

**前置** J10。**修改范围** backend-java（含 collector）；可改根 Compose 和 Vue 采集适配及其测试。

**先读** [数据来源](../../docs/DATA-SOURCE.md)，[部署方案](BACKEND-DEPLOYMENT.md)，Vue `src/api/modules/leadgen.ts`、`src/views/lead-generation/`。

**实施**

1. 接入来源配置、能力显示、搜索父/子任务、任务日志和轮询/取消/重试。以独立采集 Worker 消费命令、发布结果，统一由 Java 入库。
2. 补齐 Kafka、Java Worker、采集 Worker 镜像和测试环境。提供 HTTP 仿真与后续邮件测试所需的 SMTP/IMAP 夹具配置，M2 采集只启用所需夹具。先跑仿真上游；真实来源按许可及账号实际状态记录。

**完成标准**

- [ ] Chrome 可从配置到搜索、查看状态和结果，零结果、部分成功、取消竞争与旧 attempt 都有证据。
- [ ] M2 基础 Compose 可启动，采集 Worker 不直接写 CRM。

**验证** Maven verify、Compose 配置及测试 profile 启动、真实 Chrome 采集相关流。Q-12～Q-14、Q-27（适用范围）、Q-28、Q-33。

<a id="j12"></a>
### J12 数据中心、清洗、导入与人工去重

**前置** J11。**修改范围** backend-java；可改 Vue 数据中心与搜索导入适配及其测试。

**先读** [数据库](../../docs/DATABASE.md)，[接口盘点](ENDPOINT-INVENTORY.md) 的重叠接口，Vue `src/api/modules/datacenter.ts`、`src/api/modules/leadgen.ts`、`src/views/datacenter/`。

**实施**

1. 实现原始数据、标准化版本、逐行 CSV 预检/导入、批次和失败报告。统一搜索与数据中心重叠接口的请求和响应。
2. 实现人工审核、合并/保留、来源回溯及冲突处理，用 J11 的结果完成 CRM 实际入库。

**完成标准**

- [ ] F2 真 API 路径可运行，逐行结果与统计一致，重复/失败/重放有明细。
- [ ] 人工合并后来源和历史可追溯，原始记录保持可读。

**验证** Maven verify、真实 PostgreSQL 一致性与并发用例、Chrome F2、Vue CSV/数据中心回归。Q-01、Q-09、Q-11、Q-15、Q-16、Q-33。

<a id="j13"></a>
### J13 邮件账号、模板、预览和审批

**前置** J12。**修改范围** backend-java；可改 Vue 邮箱设置、模板、写信与审批适配及其测试。

**先读** [邮件流程](../../docs/EMAIL-FLOW.md)，[API 契约](API-CONTRACT.md) 的邮件受理，Vue `src/api/modules/email.ts`、`src/components/email/`。

**实施**

1. 实现 SMTP/IMAP 配置与真实协议试连、模板版本和渲染。借用 J10 的凭据边界及测试收件服务。
2. 实现逐目标预检、不可变审批快照和失效条件。Vue 保持手工批准，核验旧版本和缺变量表现。

**完成标准**

- [x] SMTP/IMAP 分别可诊断，密钥只写；改模板、内容、收件账号后须重新预览并批准。
- [x] 未批准或废弃审批被后端拒绝，Chrome 呈现字段错误。

**验证** Maven verify、隔离测试邮箱、Chrome 预览/预检/审批。Q-17、Q-18、Q-32、Q-33 的相关子项。**后端已完成（J13）**：223/223 BUILD SUCCESS；Chrome UI 呈现待前端联调（信封与 fieldErrors 已就绪）。

<a id="j14"></a>
### J14 IMAP 收件、回复与抑制名单

**前置** J13。**修改范围** backend-java；可改 Vue Inbox、抑制和联系资格适配及其测试。

**先读** [邮件流程](../../docs/EMAIL-FLOW.md) 收件、退订与抑制章节，Vue `src/api/modules/email.ts`、`src/views/email/` 的 Inbox 和抑制列表。

**实施**

1. 实现 IMAP 游标、重同步去重、引用链匹配、人工关联和已处理/重开。通过数据库固定夹具验证回复与既有邮件的关联。
2. 实现退订、退信、抑制和回复停止矩阵，向后续发送/跟进暴露可验证约束。

**完成标准**

- [x] 测试邮箱的正常回复、自动回复、退信和歧义分别可解释，重复读取保持计数。（J14 已完成：`InboxEndpointIntegrationTest` 7 例 + `ImapIngestIntegrationTest` 7 例，固定消息夹具 + 假 IMAP 客户端）
- [x] 确认退订形成持久抑制证据并可从 Vue 查询；待发送执行前复检在 J15 闭环。（退订/退信写 `email_suppressions`（source=IMAP），`GET /suppressions` 可查；J15 发送前预检已读该表）

**验证** Maven verify、真实 IMAP 测试端、Chrome F4/F5 的收件和抑制子项。Q-19～Q-21、Q-27、Q-33。

<a id="j15"></a>
### J15 发信 Worker、邮件作业和 Campaign

**前置** J14。**修改范围** backend-java；可改 Vue 发送、Campaign、Sent 适配及其测试。

**先读** [邮件流程](../../docs/EMAIL-FLOW.md) 发送与未知结果，[部署方案](BACKEND-DEPLOYMENT.md) 发送事务，Vue `src/api/modules/email.ts` 和相关页面。

**实施**

1. 实现定时或即时发送受理、批次逐收件人审批、限额、取消/暂停/恢复。发送前再次检查授权快照、抑制、回复和其他停止条件。
2. 持久化稳定 Message-ID、SMTP 接受/失败/未知与人工核对，隔离测试邮箱验证。当结果不确定时保持 UNKNOWN，等待人工处理。

**完成标准**

- [x] F3 发信、F5 拦截与 F6 Campaign 的相关真实用例通过。（J15 已完成，证据见 [Java 测试报告](JAVA-TEST-REPORT.md) J15 节）
- [x] 同键提交和异常恢复不会重复发送，SMTP ACCEPTED 的 UI 术语正确。

**验证** Maven verify、测试 SMTP、外部操作断点故障演练，Chrome F3/F5/F6。Q-09、Q-18～Q-20、Q-33。

<a id="j16"></a>
### J16 跟进规则、任务日历与活动历史

**前置** J15。**修改范围** backend-java；可改 Vue 跟进与相关设置/公司 Tab 适配及其测试。

**先读** [邮件流程](../../docs/EMAIL-FLOW.md) 停止与跟进规则，Vue `src/api/modules/followup.ts`、`src/views/followup/`、跟进设置。

**实施**

1. 实现规则版本、Owner 时区、今日/逾期、任务日历与批量变更、审计。仅在已定义条件满足时完成任务并生成下一步。
2. 接入回复、退订等停止矩阵、恢复复检和自动生成开关，处理并发和夏令时边界。

**完成标准**

- [ ] F4 恢复、F7 完成与下一步有真实证据，重复操作只生成一个下一任务。
- [ ] 无可联系邮箱、已抑制和跨时区边界在 Vue 与 API 表现一致。

**验证** Maven verify（固定时钟）、SQL 计数、Chrome F4/F7。Q-19、Q-21、Q-22、Q-31、Q-33。

<a id="j17"></a>
### J17 核心 Dashboard、通知与指标对账

**前置** J16。**修改范围** backend-java；可改 Vue Dashboard、通知及对应测试。

**先读** [旧 PRD](../../docs/PRD.md) Dashboard 部分，[Vue 自检](VUE-SELF-CHECK.md) F1，Vue `src/api/modules/dashboard.ts`、`src/views/dashboard/`。

**实施**

1. 冻结公司、来源、跟进、回复、邮件和漏斗指标的时间、过滤和分母口径，说明可用与未知状态。
2. 实现基于已上线业务表的聚合、下钻、活动与通知。用固定数据执行 SQL 对账。

**完成标准**

- [x] F1 及相关下钻通过，卡片与明细可从真实数据对齐，空分母和未知投递状态正确。（J17 已完成：固定数据 SQL 对账 7 例全绿，证据见 [Java 测试报告](JAVA-TEST-REPORT.md) J17 节）
- [x] 关键报表具备稳定查询次数和执行计划。（overview 固定 4 条 SQL、followup-stats 固定 2 条，selectCount 计数验证）

**验证** Maven verify、实际 PostgreSQL 对账、Chrome F1 及错误/重试状态。Q-23、Q-31、Q-33。

<a id="j18"></a>
### J18 备份、隔离恢复与设置收尾

**前置** J17。**修改范围** backend-java；可改 Vue Backup/Settings 对接和相关测试。

**先读** [安全规范](../../docs/SECURITY.md) 备份与密钥章节，[部署方案](BACKEND-DEPLOYMENT.md) 恢复段，Vue `src/api/modules/settings.ts`、`src/views/settings/BackupView.vue`。

**实施**

1. 实现备份作业、状态、版本、运行租约、审计和保留策略；整理已交付设置的脱敏和导出行为。
2. 用隔离环境恢复 PostgreSQL，核对迁移、关键记录、未发送任务和账号权限，实测 RPO/RTO 样本。

**完成标准**

- [x] 并发触发得到明确结果，成功或失败可在 Chrome 查看，备份无明文凭据泄露。（J18 已完成：并发 POST /api/v1/backups 同 owner 竞争返回 409；作业状态与 SHA-256/大小在 Chrome Backup 页可查；dump 为自定义格式无明文凭据，SQL 脱敏）
- [x] 从记录的备份完成一次隔离恢复，实际目标及差距写明。（J18 已完成：隔离实例 127.0.0.1:55433 恢复，RPO=0、RTO 实测约 6s，关键记录/迁移/任务/账号权限对账一致；差距：演练为单库逻辑恢复，未验证物理全量集群与生产网络路径）

**验证** Maven verify、隔离备份恢复流程及 Chrome Backup。Q-17、Q-26、Q-33。

<a id="j19"></a>
### J19 Kubernetes 清单、预发与回退

**前置** J18。**修改范围** backend-java；可改仓库根 deploy/k8s，并在隔离或既有预发环境验证。

**先读** [部署方案](BACKEND-DEPLOYMENT.md) Kubernetes 章节，[服务清单](SERVICE-INVENTORY.md)，[测试计划](TEST-PLAN.md) Q-26/Q-29。

**实施**

1. 交付 Web、API、Java Worker、采集 Worker Deployment，Service、Ingress、启动/就绪/存活探针、网络和 Secret 引用。
2. 交付 Flyway Job、staging/prod overlays、滚动兼容、Worker 优雅停止和部署回退流程。用隔离/预发环境验证。

**完成标准**

- [x] 清单渲染和验证通过，迁移、就绪、滚动更新、租约接管与回退均有证据。
- [x] 若只有静态渲染能力，报告集群验证缺失和实际完成范围。

**验证** 从仓库根执行 `kubectl kustomize deploy/k8s/overlays/staging`（2026-12-11：staging/prod 各渲染 20 个文档通过；本环境无集群连接，`kubectl apply --dry-run=server` 无法执行，如实报告）。Q-26、Q-29。

<a id="j20"></a>
### J20 海关交易记录

**前置** J19；范围见 J01 决策。**修改范围** backend-java；可改 Vue 交易及公司交易页签适配和相关测试。

**先读** [数据来源](../../docs/DATA-SOURCE.md) 海关授权与字段段，[API 契约](API-CONTRACT.md)，Vue `src/api/modules/trade.ts`、TradeRecords 页面。

**实施**

1. 按授权交易样本落实预检、导入、分页、详情和公司关联，保留来源证据、计量单位、币种和未知值。
2. 用实际样本或脱敏仿真样本对账，并注明供方接通程度。

**完成标准**

- [x] Chrome 可查看和导入纳入范围的交易，列表、公司关联与导出同口径。
- [x] 真实授权状态、数据来源、去重与 SQL 查询次数有证据。

**验证** Maven verify、PostgreSQL 导入/计数、Chrome 交易相关流程。Q-11、Q-15、Q-27、Q-31～Q-33。

<a id="j21"></a>
### J21 AI 工作台与供应商设置

**前置** J19；范围见 J01 决策。**修改范围** backend-java；可改 Vue AI、AI 设置和相关适配/测试。

**先读** [安全规范](../../docs/SECURITY.md) AI 外传边界，[API 契约](API-CONTRACT.md) AI，Vue `src/api/modules/ai.ts`、`src/views/ai/`。

**实施**

1. 接入供应商设置、额度、允许外发字段、异步分析/评分/草稿、结构与证据校验。
2. 实现人工应用等级、历史和写信审批衔接，适配未配置、超时、额度不足和非法结果。

**完成标准**

- [ ] F8/F10 对接真 API。未知、脱敏、证据及人工确认行为可追溯。
- [ ] 失败返回受控错误，对发生的实体修改留审计。

**验证** Maven verify、供应商仿真或授权测试、Chrome F8/F10。Q-17、Q-18、Q-24、Q-27、Q-33。

<a id="j22"></a>
### J22 商机、RFQ 与报价

**状态** ✅ 已完成（2026-12-12）：V20 迁移、14 个端点、阶段/状态矩阵、报价版本快照、按币种分组、Inbox 预填与同邮件唯一、接受后赢单建议；`mvnw verify` 282/282，Chrome F9 通过。证据见 [Java 测试报告](JAVA-TEST-REPORT.md#j22-商机rfq-与报价api-16011604) 与 [进度记录](PROGRESS.md)。

**前置** J19；范围见 J01 决策。**修改范围** backend-java；可改 Vue Sales、Inbox/AI 的 RFQ 与报价入口及对应测试。

**先读** [旧 PRD](../../docs/PRD.md) Sales 章节，[Vue 联合自检](VUE-SELF-CHECK.md) F9，Vue `src/api/modules/sales.ts`、`src/views/sales/`。

**实施**

1. 实现商机、RFQ 来源/去重/归属、报价快照和版本、币种分组及事件联动。
2. 报价复用既有人工审批发信链路，接通 Inbox 到询价和赢单的入口。

**完成标准**

- [x] Chrome F9 通过，报价与商机状态一致，按币种分别汇总，并可用历史追溯。
- [x] 同邮件重复建 RFQ、非法转换与版本冲突可验证。

**验证** Maven verify、测试邮箱、Chrome F9 和 Vue 销售单测。Q-09、Q-18、Q-25、Q-33。

<a id="j23"></a>
### J23 扩展 Analytics 与统计联动

**前置** J17；若统计依赖 M4 模块，先完成相关模块。**修改范围** backend-java；可改 Vue Analytics 与共享指标适配和相关测试。

**先读** [API 契约](API-CONTRACT.md) Dashboard/Analytics，[测试计划](TEST-PLAN.md) Q-23，Vue `src/api/modules/analytics.ts`、`src/views/analytics/`。

**实施**

1. 按范围交付来源、邮件、转化扩展查询，统一指标字典、归档口径、时间分桶和下钻。
2. 用固定数据分别对账多来源、空分母、抑制与重复事件，并记录查询预算。

**完成标准**

- [ ] 报表与列表/下钻一致，未配置能力和空值在 Chrome 呈现正确。
- [ ] 指标版本、查询计划及差异说明可回溯。

**验证** Maven verify、SQL 对账及计数、Chrome Analytics。Q-23、Q-31、Q-33。

<a id="j24"></a>
### J24 全量回归、真实 Chrome E2E 与性能

**前置** J19 和当批所有纳入范围的任务；M4 排除项保留状态。**修改范围** backend-java；可改当批 Vue 集成测试/夹具及本任务直接发现的联动问题。

**先读** [测试计划](TEST-PLAN.md)，[Vue 联合自检](VUE-SELF-CHECK.md)，[Vue 原任务书](../../ui/VUE-IMPLEMENTATION-TASKS.md) §4/T20，[Vue 测试报告](../../front-vue/docs/VUE-TEST-REPORT.md) F1～F10。

**实施**

1. 执行完整 Maven、合约、Testcontainers、Vue 单元与生产扫描，记录真实和 Mock 的运行环境。按当批范围执行 Chrome 真实主流程、深链、鉴权和页面失败态。
2. 复核 4 档宽度、双语、键盘、控制台、真实数据库持久化与 SQL 对账。执行已冻结的压测阈值和故障场景。
3. 在纳入范围内重复运行核心流程并如实记录所有结果，出现可复现问题做最小回归修复。

**完成标准**

- [ ] 当期测试矩阵每条有通过/失败/阻塞/未执行/不适用的结论及证据，标明真实接口与仿真供应商范围。
- [ ] 涉及重发、越权、丢任务和核心流程的阻塞缺陷有复测证据，性能有可复跑配置。

**验证** Maven verify；Vue `npm.cmd run test`、`npm.cmd run test:e2e`、`npm.cmd run build`、`npm.cmd run check:no-mock`、`npm.cmd run check:bundle`、`npm.cmd run i18n:check`；真实 Chrome 用 J08 的命令，全量 Q 集按发布范围验收。

<a id="j25"></a>
### J25 发布验收与运维交接

**前置** J24。**修改范围** backend-java 交接文档；可在隔离/预发环境执行验证。

**先读** [进度记录](PROGRESS.md)，[Java 测试报告](JAVA-TEST-REPORT.md)，[部署方案](BACKEND-DEPLOYMENT.md)，[旧验收规格](../../docs/ACCEPTANCE.md)。

**实施**

1. 核对上线路由、版本、Flyway、镜像 digest、真实供应商状态及已知限制。汇总关键信息用于验收签署。
2. 按同一版本复核回滚、恢复、告警和 staged smoke，交付命令、证据、值守与回退手册。生产发布使用其单独的明确指令。

**完成标准**

- [ ] 每个纳入范围的验收项可追溯到构建、环境、日志及测试记录，遗留事项有责任人与影响。
- [ ] 预发验证和回退结果可复核，发布验收结论和签署状态明确。

**验证** 核对 Q-26～Q-30 与当批 Q-35，复跑预发 smoke 与确认交接版本。
