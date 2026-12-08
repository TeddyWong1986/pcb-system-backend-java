# PCB Lead Intelligence — Java 后端

模块化单体，Spring MVC（Servlet 栈）+ JDBC 阻塞访问。一个 JAR 按 `app.role` 承担三种进程职责：
`api`（对外 HTTP）、`worker`（异步作业与 Kafka 消费）、`migration`（一次性 Flyway 迁移）。

任务书：[api-integration/JAVA-IMPLEMENTATION-TASKS.md](api-integration/JAVA-IMPLEMENTATION-TASKS.md)，
开发约束：[api-integration/JAVA-DEVELOPMENT-INSTRUCTIONS.md](api-integration/JAVA-DEVELOPMENT-INSTRUCTIONS.md)。

## 1. 环境要求

| 项目 | 版本 | 说明 |
|---|---|---|
| JDK | **21**（构建期硬性约束 `[21,22)`） | 由 `maven-enforcer-plugin` 校验，低于/高于都直接失败 |
| Maven | 由 Wrapper 提供 3.9.9 | 不依赖本机 Maven 版本；Wrapper 要求 Maven `[3.9,)` |
| PostgreSQL | 16 | J03 起接入；J00 骨架不需要 |
| Redis / Kafka | Redis 7 / Kafka KRaft | J05、J09 起接入；J00 骨架不需要 |
| 编码 | UTF-8 | 源码与日志均为 UTF-8 |

本仓库不提交 JDK。若本机 `JAVA_HOME` 不是 21，构建前显式指定：

```powershell
$env:JAVA_HOME = 'E:\AICache\jdk\jdk-21.0.13.1+2'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
```

## 2. 构建与验证

```powershell
cd E:\pcb-system\backend-java
.\mvnw.cmd -v                      # 确认 Maven 3.9.9 + Java 21
.\mvnw.cmd -B dependency:tree      # 依赖树
.\mvnw.cmd -B verify               # 编译 + 单元/smoke 测试 + 打包
```

产物：`target/pcb-lead-intelligence.jar`（Spring Boot 可执行 JAR）。

## 3. 三种运行角色

角色来源优先级：命令行 `--app.role=` → 环境变量 `APP_ROLE` → 默认 `api`。
非 API 角色会自动追加同名 profile（`worker` / `migration`），把该角色的运行特性绑在角色上。

### API

```powershell
java -jar target\pcb-lead-intelligence.jar --app.role=api --spring.profiles.active=local
```

- 启动 Servlet 容器，默认端口 8080（`SERVER_PORT` 覆盖）。
- 装配 `SecurityFilterChain`：除运维与文档端点外，**默认拒绝一切**，未认证返回 401。
- 骨架期不需要数据库：`local` profile 关闭 Flyway 与 DB/Redis/Kafka 健康指示器。

### Worker

```powershell
java -jar target\pcb-lead-intelligence.jar --app.role=worker
```

- `WebApplicationType.NONE`：不启动 Tomcat，不监听任何端口（已实测 `LISTENING_PORTS=0`）。
- `spring.main.keep-alive=true`，并启用 Kafka 监听器（`KAFKA_LISTENER_AUTO_STARTUP`）。
- 不加载安全过滤链与任何 MVC 组件。

### 迁移

```powershell
$env:DB_URL = 'jdbc:postgresql://localhost:5432/pcb'
$env:DB_USERNAME = 'pcb'
$env:DB_PASSWORD = '<从密钥管理系统注入>'
java -jar target\pcb-lead-intelligence.jar --app.role=migration
```

- 启用 Flyway，连接池压到 1 个连接，迁移完成后进程自行退出（退出码即结果）。
- 这是**唯一**迁移入口；API 与 Worker 都不会自动迁移（`spring.flyway.enabled` 默认 `false`）。

## 4. 健康检查

| 端点 | 用途 | 骨架实测 |
|---|---|---|
| `GET /actuator/health/liveness` | 进程存活，供容器 livenessProbe | `200 {"status":"UP"}` |
| `GET /actuator/health/readiness` | 就绪，供容器 readinessProbe | `200 {"status":"UP"}` |
| `GET /actuator/health` | 聚合健康 | `200 {"status":"UP",...}` |
| `GET /actuator/info` | 运行信息 | 200 |
| `GET /v3/api-docs` | OpenAPI 3 | `200` |
| `GET /swagger-ui.html` | Swagger UI | `200`（重定向到 `/swagger-ui/index.html`） |

约束：

- 以上端点**均匿名可达**（探针不能带令牌）；其余路径一律需要认证。
- `local` profile 打开健康明细便于本地排查；`prod` 保持 `show-details=never`，不泄露组件细节。
- `prod` 的 readiness 组固定为 `readinessState,db`：PostgreSQL 不可达时 readiness 返回 **503**，
  而 liveness 仍为 200——数据库抖动只摘流量，不触发容器重启。`local` 的 readiness 不依赖外部组件。
  实测（本机无 PG）：`local` → readiness 200；`prod` → readiness 503。

停止：

```powershell
Stop-Process -Id <pid>            # 优雅停机（server.shutdown=graceful）
docker stop <container>           # 容器场景发送 SIGTERM，同样走优雅停机
```

## 5. 配置

全部外部依赖通过环境变量注入，默认值只指向本机开发地址，仓库内**不含任何真实凭据**。

| 变量 | 默认 | 说明 |
|---|---|---|
| `APP_ROLE` | `api` | `api` / `worker` / `migration` |
| `SPRING_PROFILES_ACTIVE` | — | 生产用 `prod`；本地用 `local` |
| `SERVER_PORT` | `8080` | API 端口 |
| `DB_URL` | `jdbc:postgresql://localhost:5432/pcb` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `pcb` / 空 | 生产必须由密钥注入 |
| `DB_POOL_MAX_SIZE` / `DB_POOL_MIN_IDLE` | `10` / `2` | Hikari 连接预算 |
| `DB_POOL_CONNECTION_TIMEOUT_MS` | `3000` | 取连接超时 |
| `DB_STATEMENT_TIMEOUT_SECONDS` | `30` | MyBatis 语句超时 |
| `FLYWAY_ENABLED` | `false` | 仅迁移角色开启 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / 空 | 限流与缓存 |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | |
| `KAFKA_CONSUMER_GROUP` | `pcb-api` | Worker 部署时按作业改 |
| `KAFKA_LISTENER_AUTO_STARTUP` | `false`（worker profile 为 `true`） | |
| `SERVER_MAX_THREADS` / `SERVER_MIN_SPARE_THREADS` | `200` / `10` | Tomcat 线程 |
| `SERVER_MAX_CONNECTIONS` / `SERVER_ACCEPT_COUNT` | `8192` / `100` | 连接与排队 |

样例见 [.env.example](.env.example)。真实值只放环境或密钥管理系统。

## 6. 目录约定

```
backend-java/
├── src/main/java/com/pcb/leadintelligence/
│   ├── PcbLeadIntelligenceApplication.java   唯一入口，按角色决定 Web 栈
│   ├── platform/                             跨模块基础设施
│   │   ├── config/    安全、OpenAPI、角色装配
│   │   ├── role/      运行角色枚举与持有者
│   │   └── observability/  X-Request-Id 与启动摘要
│   ├── auth/ crm/ leadgen/ datacenter/ email/
│   ├── followup/ analytics/ ai/ sales/ settings/   业务模块（J00 只建目录与说明）
├── src/main/resources/
│   ├── application.yml / -local.yml / -worker.yml / -migration.yml / -prod.yml
│   └── db/migration/                         Flyway 版本化脚本（J03 起）
└── src/test/java/                            单元与 smoke 测试
```

业务模块内部按 `controller / service / mapper / dto / domain` 分层；HTTP DTO 与持久层实体分开，
构造注入，不跨模块直接引用他模块的 Mapper。

## 7. 当前边界（J00）

已交付：工程与 Wrapper、依赖锁定、三角色装配、默认安全基线、Actuator 探针、OpenAPI 元数据、
配置样例与 smoke 测试。

不在 J00 范围，由后续编号验收：

| 能力 | 编号 |
|---|---|
| 业务表结构与迁移脚本 | J03 |
| JWT 校验、登录、刷新与权限点 | J05 |
| Redis 限流、Hikari 线程与 SQL 超时的真实压测 | J04 |
| Kafka 生产/消费（Outbox/Inbox） | J09 |
| 真实 Vue 联调与 Playwright E2E | J08、J20 |
| Compose / 镜像 / 部署 | J18 |
