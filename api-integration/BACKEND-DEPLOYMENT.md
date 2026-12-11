# Java 后端与部署方案

版本 0.2，设计提案。各阶段服务数和容器口径见 [服务清单](SERVICE-INVENTORY.md)，验证命令见 [测试计划](TEST-PLAN.md)。

## 进程与基础设施

```mermaid
flowchart LR
  B[浏览器 Vue] --> W[Nginx / Web]
  W -->|同源 API| A[Java API / Spring MVC]
  A -->|业务事务与 Outbox| P[(PostgreSQL)]
  A -->|限流与可重建缓存| R[(Redis)]
  J[Java Worker] <-->|调度 / Outbox / 结果落库| P
  J <-->|命令与结果| K[(Kafka)]
  K <-->|采集命令与结果| C[采集 Worker]
  J --> M[SMTP / IMAP]
  J --> L[AI 供应商]
  C --> S[已授权数据源]
```

| 组件 | 实施职责 |
|---|---|
| Java 21 + Spring Boot 3.x | 模块化单体，按 auth、crm、leadgen、datacenter、email、followup、analytics、ai、sales、settings 划分。API 与 Java Worker 可复用同一镜像并以配置选择进程角色。API 提供 REST、鉴权和短事务，Worker 处理调度、外部阻塞调用和 Kafka 消费。 |
| Spring MVC + Spring Security | Spring Boot 3 Servlet 栈、`SecurityFilterChain`、JWT Resource Server、统一异常响应。外部同步 HTTP 调用用 `RestClient`，SMTP/IMAP 和耗时供应商请求放入 Worker。 |
| MyBatis-Plus + JDBC + HikariCP | PostgreSQL 持久化、复杂查询自定义 Mapper SQL、固定排序字段映射、乐观锁和稳定分页。Flyway 为 schema 唯一迁移入口。 |
| PostgreSQL 16 | 业务事实、作业状态、审计、会话、Outbox/Inbox、幂等响应、归档和统计数据。Owner 归属查询与关联均通过持久层约束。 |
| Redis 7 | 登录/接口限流、可重建聚合缓存；缓存键包含 Owner、指标版本、区间和时区。登录限流存储不可用返回可诊断的 503，统计缓存不可用回源并限制并发。 |
| Apache Kafka（KRaft） | 派发需要重试的任务和处理结果；按聚合 ID 分区，需要消费幂等及失败对账。单节点用于本地，生产采用托管或已有的多副本集群。 |
| 独立采集进程 | 沿用旧设计的 Python Worker 边界，使用授权来源并控制频率。只消费采集命令、发布结果或授权对象引用。Java 校验并写入 CRM 数据和任务状态。 |

在 API-01 锁定 Spring Boot 3.x 维护分支及补丁版本、MyBatis-Plus Boot 3 starter、JDBC、Spring Kafka、Swagger（Swagger UI + OpenAPI 3）与 Java 基础镜像。首轮证据包含 Maven 依赖树、启动日志和 PostgreSQL、Redis 联通，Kafka 的集成证据按 M2 补录。

## MVC 与 JDBC 的事务边界

MyBatis-Plus 通过阻塞 JDBC 访问 PostgreSQL。已验证的 Owner ID 从 Spring Security 主体显式传给同步 Service，由 Spring 代理边界内的 `@Transactional` 或 `TransactionTemplate` 管理事务。一次事务内的 Mapper 调用保持同一线程，供应商 HTTP、SMTP 和 Kafka 网络 I/O 放在事务之外。JWT 签名校验后的 `sid` 有效性通过索引查询确认。

按 PostgreSQL 连接预算约束 MVC 请求线程、连接获取等待、Hikari 上限、Worker 并发、SQL 超时及不同副本总连接数。应用捕获到连接池饱和时返回规范的 503；Tomcat 或入口在更早阶段拒绝时按网关错误处理并保留请求编号。压测观测 HTTP 延迟、线程占用和连接池等待。前端停止轮询时客户端可以放弃结果，已在运行的 SQL 受语句超时约束。

本项目的 API 是短请求，长操作通过 Kafka 与作业状态查询。MVC 能直接承接短 JDBC 事务，配置集中在 Servlet 和 JDBC 两个并发边界。WebFlux 需要为阻塞 JDBC 单独增加隔离和上下文切换。后续出现大量长连接且有端到端非阻塞数据链路时，再以压测数据复评。第一期按默认 Servlet 线程模型建立基线，Java 21 虚拟线程属于后续可测的优化选项，启用后仍须限制数据库并发。

## 数据、调度和故障恢复

- 基础表包括 `users`、`auth_sessions`、`companies`、`contacts`、`lead_sources`、`searches`、`crawl_tasks`、`raw_data`、`normalized_data`、`duplicate_reviews`、`import_batches`、`email_approvals`、`email_send_jobs`、`email_messages`、`email_events`、`imap_checkpoints`、`suppressions`、`followup_tasks`、`idempotency_records`、`outbox_events`、`consumer_inbox`、`audit_events`。实际列、保留期限及约束由对应迁移明确。基础引用使用显式外键，关键父子关系约束 Owner 一致。
- 创建任务时，在同一 PostgreSQL 事务写任务、幂等记录和 Outbox。发布器以 `FOR UPDATE SKIP LOCKED` 短事务取得租约，Kafka 确认后按租约标记已发布。确认后崩溃可造成重投，消费端按 `consumerGroup + eventId` 唯一去重，在同一 PostgreSQL 事务完成业务状态与 Inbox 写入，提交后确认 offset。不同消息 ID 的同一业务结果再用 `taskId + attempt + resultId` 等业务键拦截。
- Kafka 主题建议 `pcb.crawl.command.v1`、`pcb.crawl.result.v1`、`pcb.email.send.v1`、`pcb.email.sync.v1`、`pcb.ai.run.v1`，按需创建。事件封套至少有 `eventId, eventType, schemaVersion, ownerId, aggregateId, attempt, occurredAt, traceId, payload`。使用业务主键、内容引用及脱敏错误摘要；正文、凭据、大文件独立受控存储。对重投、乱序按状态和版本做条件更新。
- 定时任务以 PostgreSQL `due_at` 和带租约的记录驱动。多个 Worker 可并发抢占，过期租约须按动作是否可安全重试处理。临时上游失败有有限次数和退避，永久失败保存分类和审计，耗尽进入死信与告警；人工重放前核对业务状态和权限。外部发送有断点不确定时进入 `UNKNOWN`。
- 邮件执行前通过短事务检查抑制、待处理回复、审批指纹、账号限额及状态，抢占发送权并持久化 `SENDING` 与稳定 Message-ID。抑制先提交时拦截发信；SMTP 已开始交互后记录实际结果。发送权过期、已交付但未记录或传输边界不明时进入核对流程。IMAP 断点记录账号 / 文件夹 / UIDVALIDITY / UID，事件去重和停止待发邮件同事务。
- 归档保留公司来源、联系人和活动历史。疑似重复进入人工队列。合并在事务中校验来源、版本和归属，将活动、关联与审计按合并规则落库。金额用 PostgreSQL `numeric` + 币种保存；时刻用 `timestamptz`；CSV 失败明细、原始数据和备份按级别授权与保留。

## Docker Compose 和 Kubernetes 交付清单

以下路径已随 API-18（J04）/ API-19（J19）交付。**J19 验证证据**：`kubectl kustomize deploy/k8s/overlays/{staging,prod}` 各渲染 20 个文档通过（kubectl v1.36.1 / Kustomize v5.8.1）；本环境无集群连接，`kubectl apply --dry-run=server` 无法执行，如实报告。

| 文件 | 内容与验证 |
|---|---|
| `compose.yaml`、`.env.example` | Web、API、Java Worker、采集 Worker、PostgreSQL、Redis、单节点 Kafka 和一次性迁移容器。按里程碑启用服务；测试可启用 SMTP/IMAP 测试服务器和供应商仿真进程。基础设施在内部网络，Web 为统一入口。配置健康检查、依赖等待、持久卷及重启策略。 |
| `backend-java/Dockerfile` | Maven Wrapper 多阶段构建，Java 21 非 root 运行，镜像以 git SHA 标记；相同镜像可按配置以 API、Worker 或迁移角色启动。 |
| `front-vue/Dockerfile`、`deploy/nginx/default.conf` | Node 构建后用 Nginx 托管，`VITE_API_BASE_URL=/api/v1`，`VITE_USE_MOCK=false`。将 `/api/v1/**` 保留完整路径转发到 API，SPA 路由回退到 `index.html`，API 的 4xx/5xx 原样返回。指纹静态资源长缓存，入口 HTML 短缓存。 |
| `deploy/k8s/base/api-deployment.yaml`、`worker-deployment.yaml`、`collector-deployment.yaml`、`web-deployment.yaml` | 独立 Deployment，按需配置 Service 与滚动更新。设置 requests/limits、非 root、安全上下文、退出等待和探针。浏览器走 Web Nginx，两个 Worker 无公网入口。 |
| `deploy/k8s/base/ingress.yaml`、`migrate-job.yaml`、`configmap.yaml`、`network-policy.yaml`、`kustomization.yaml` | TLS Ingress、每版本单次 Flyway Job、非密配置、数据库/消息/供应商网络策略。引用预注入 Secret 或外部 Secret，镜像按 digest 固定。 |
| `deploy/k8s/overlays/staging/`、`deploy/k8s/overlays/prod/` | 环境入口、镜像、容量和依赖地址。PostgreSQL、Redis、Kafka 使用环境提供的服务；测试夹具只在测试环境启用。 |

- **探针**使用内部 Actuator liveness/readiness，startupProbe 为冷启动留预算。API readiness 依赖 PostgreSQL，可受理落库且等待 Outbox 投递时保留可用，Kafka 积压通过独立指标告警。Worker 分别暴露运行探针和 Kafka/数据库连接检查，并配置实际的健康服务端口。Ingress 只暴露业务入口。
- **发布**先验证备份，再执行应用兼容的 expand 迁移，随后滚动发布 API、Worker 和 Web，做同源烟测及真实数据链路验证。停止 Worker 时暂停拉取并结束或接管租约。收缩迁移留在后续版本，确保上一版镜像和在途 Kafka 事件可继续处理。
- **恢复**应用故障优先回退镜像和配置；数据库误变更使用已演练的恢复或向前修复方案。备份到独立存储并在隔离环境恢复，核验迁移版本、业务行数、权限及关键关联，记录实测 RPO/RTO。（J18 已交付：`POST /api/v1/backups` 受理作业 → `pg_dump -Fc` 生成自定义格式 dump + 文件 SHA-256；并发同 owner 竞争返回 409；保留策略 `retention-days` 清理过期作业。隔离恢复演练已在独立 PG 实例（55433）完成：迁移版本一致、company/contact/task/account 计数一致、open 任务与账号权限保留，**RPO=0、RTO 实测约 6s**，报告 `E:/AICache/pcb-backups/j18-drill/report.json`。差距：演练为单库逻辑恢复，未验证物理全量集群与生产网络路径）
- **运维**以 `X-Request-Id` 和事件 `traceId` 关联日志。监控 HTTP 延迟、错误率、连接池、Outbox 最老积压、消费滞后、死信、发送 UNKNOWN、IMAP 断点和备份结果。日志屏蔽认证信息、密钥、完整邮件正文和联系人敏感数据。
