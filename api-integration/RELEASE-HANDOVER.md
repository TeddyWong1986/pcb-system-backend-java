# 发布验收与运维交接（J25 / API-21.01～21.04，J26 更新基线）

日期：2026-12-12（America/Los_Angeles）｜执行：Lead｜依据：J24 全量回归结论 + J25 预发等价验证 + J26 基线冻结（`f530778` / `c8c8206`）

## 1. 发布结论

**有条件发布（限 M1 核心链路）**。

理由：M1～M3 主链路（登录/公司/联系人/邮箱账号与模板/预览审批/发送受理/跟进/销售/交易/分析/AI 设置）在同一构建上通过后端全量 300/300（J26 复跑）、Vue 457 用例、Mock E2E 38/38、真实 Chrome 9/9（J26 复跑）、预发 smoke 15/16（唯一不一致为检查脚本口径，见 §5）、备份恢复与回退实测、压测 5/5。**不具备**无条件发布条件的项：

| 前置条件 | 责任方 | 说明 |
|---|---|---|
| C1 明确对外范围：**Inbox（IMAP 收件/回复/抑制重检）不在本次发布** | 产品 + Owner | J14 未执行：`GET /api/v1/emails`、`POST /api/v1/emails/sync` 无实现，Inbox 页呈失败态（J24/Q-33 已显式豁免） |
| C2 提供生产凭据与密钥：JWT 私钥、SMTP/IMAP 账号、DB/Redis 口令、`AUTH_ALLOWED_ORIGINS` | OPS | 当前 `app.auth.jwt.private-key` 未配置时会生成临时密钥，重启即全员掉线（本轮日志已复现该 WARN） |
| C3 确认部署形态：进程直部署（本次已验）或容器（**未验**：镜像 digest、Compose 容器态、K8s 演练均未执行） | OPS | 若走容器，需先补 Q-28/Q-29 与 digest 取证 |
| C5 外部供应商验收按 Q-27 记为「无」 | Owner | 无授权账号，本轮未做任何供应商真实验证，不得对外宣称已对接 |

C4（M2 夹具）已于 **J26 关闭**：`--app.role=mock-upstream` 改为独立启动源（只扫 `leadgen.mock`、不连库/Redis、无鉴权），5 个角色实测可起、migration 退出码 0；Compose 夹具探针改 `/actuator/health` 并补齐 `worker`/`collector` 依赖。容器态仍未验（并入 C3）。

发布放行判定人：Owner；技术放行：Lead；运维执行：OPS。回滚判定权同在 Owner。

## 2. 版本矩阵（本次验收基线）

| 组件 | 值 | 取证 |
|---|---|---|
| backend 提交 | `f530778`（J26 代码基线；其后仅有 `api-integration/*.md` 文档提交，不改变 jar） | `E:\AICache\j26-logs\baseline.txt` |
| backend jar | SHA-256 `F8101164…EDFC0F4`，73,048,826 B | `j26-logs\baseline.txt` |
| front-vue 提交 | `c8c8206`（J26，2026-12-12） | 同上 |
| front-vue 工作区 | **干净**（`git status --porcelain` 为空；本机调试产物经 `.git/info/exclude` 排除，不入库） | `j26-logs\baseline.txt` |
| Web 产物 dist | 224 个文件；manifest SHA-256 `f82b7c55…33276`；`index.html` `33d65d90…2965d`（1,154 B）；提交前后两次构建哈希一致 | `j26-logs\dist-manifest.txt`、`dist-manifest-rebuild.txt` |
| Flyway 最高版本 | V21（`flyway_schema_history` 全部 success，失败记录 0） | `j26-logs\baseline.txt` |
| OpenAPI 契约 | `contracts/openapi/pcb-v1.yaml` | 合约脚本随 verify 运行 |
| 部署清单 | `deploy/k8s/base`（deployment/service/ingress/configmap/secret模板 + migrate Job）、`overlays/staging`、`overlays/prod` | 目录 |
| 镜像 digest | **未执行**（本机无容器运行时） | 有环境时：`docker buildx imagetools inspect <ref>` / `crane digest <ref>` |

## 3. 上线路由与能力范围

- **API**：`/api/v1/**` 以 `contracts/openapi/pcb-v1.yaml` 为准；运行时多出路径（M2 采集、交易扩展等）只计数不失败（沿用 J23 差异说明）。
- **Vue**：40 个生产页面（`front-vue/src/router/routes.ts`）；J24 真实 E2E 巡检 14 个代表页，Mock 全路由冒烟 41 条路由 × 4 档宽度。
- **能力三态**（配置态 / 实际连接态 / 验证态）：

| 能力 | 配置态 | 实际连接态 | 验证态 |
|---|---|---|---|
| 登录/会话/刷新 | 已交付 | 已验（真实 HTTPS 入口） | 通过 |
| 公司/联系人/交易/跟进/销售/分析 | 已交付 | 已验 | 通过 |
| 邮箱账号凭据加密 + 模板 + 预览 + 审批 + 发送受理 | 已交付（SMTP 需真实账号） | 本地为桩 SMTP | 受理语义通过（`Accepted (SMTP)`），真实投递未验 |
| IMAP 收件/回复/抑制重检 | **未交付（J14）** | 无 | 未执行 |
| 外部数据源（海关/B2B/搜索） | 采集适配已交付 | 无授权账号 | 未执行（Q-27） |
| AI 供应商 | 已交付（可未配置降级） | 无授权 key | 未配置路径通过 |

## 4. 预发等价 smoke（prod profile，真实 PG/Redis）

环境：Temurin 21.0.13.1、`SPRING_PROFILES_ACTIVE=prod`、`APP_ROLE=api`、真实 PostgreSQL 16（55432，库 `pcb_j24_e2e`）、Redis 5、备份目标 `E:/AICache/pcb-backups`。证据：`j25-logs\smoke.json`（15/16，耗时 3.1s）。

| 检查 | 期望 | 实测 | 证据 |
|---|---|---|---|
| `/actuator/health`、`liveness`、`readiness` | UP | UP ×3（detail 按 prod 隐藏） | requestId 记录在 smoke.json |
| CSRF 下发 | token + cookie | 200，cookie `Path=/api/v1/auth; Secure; SameSite=Strict; Max-Age=7200` | 同上 |
| 登录 | 200 + refresh cookie | 200，refresh cookie `HttpOnly; Secure; SameSite` | 同上 |
| 六条共享路由 | 200 + 封套 + `X-Request-Id` | companies / contacts / email-accounts / followups / opportunities / analytics-email 全部 200 | 同上 |
| 422 越界分页 | 422 + `PAGE_SIZE_EXCEEDED` | 一致 | 同上 |
| 401 无令牌 | 401 + `UNAUTHENTICATED` | 一致 | 同上 |
| 429 登录限流 | 第 6 次触发 | 第 6 次 429（`retryAfterSeconds=899`，按 IP 计） | 同上 |
| 真实 Chrome smoke | 全绿 | **9/9**（1.9m），含 J20 交易、J24 全页巡检、重启持久化 | `j25-logs\chrome-smoke.log` |

口径说明：唯一「不通过」项是检查脚本要求 `pcb_csrf` 带 HttpOnly。双提交设计下 token 由响应体下发、服务端比对 cookie，**不应** HttpOnly；本轮按设计修正口径，不改代码。

## 5. 备份 / 恢复 / 回退复核

| 项 | 命令/入口 | 结果 | 证据 |
|---|---|---|---|
| 手工备份 | `POST /api/v1/backups` | `BK-0145` COMPLETED，2.1 MB，checksum `7f38bb79…`，目标 `E:/AICache/pcb-backups`，保留 30 天，计划「daily 02:00 UTC」 | `j25-logs\backup.json` |
| 恢复（隔离库） | `pg_restore --no-owner -d pcb_j25_restore <dump>` | **1745 ms**；`companies=1006 / contacts=3002 / inbox=500 / users=1 / pending_outbox=0`，与源库逐项相等 | `j25-logs\restore.json`、`restore-counts.txt` |
| RPO | 备份周期决定（daily 02:00 UTC + 手工触发） | 最坏 **≤24h**；手工备份实测窗口 ~0.9s，全量 2.1 MB | 同上 |
| RTO | 恢复到可用 | **≈1.7s（restore）+ 16s（进程启动）≈18s**（同机型、同数据量） | 同上 |
| 应用回退 | 用上一提交 `71d28fb` 重新构建 jar，以 8081 端口连同一 V21 库 | 启动成功，`readiness=UP`，smoke 15/16（同上口径）→ **旧版本可直接跑在新 schema 上** | `j25-logs\rollback-smoke.json`、`rollback-check.txt` |
| 数据回退 | 迁移前向兼容 | 本次无破坏性迁移；回退只需换产物，**不回滚 schema** | 迁移 V1～V21 |
| K8s 回退 | `kubectl rollout undo deployment/pcb-api -n <ns>` | **未执行**（无集群） | — |

注意：登录限流按 **IP** 计数且跨进程共享（8081 演练的 5 次失败尝试导致 127.0.0.1 被拒 899s）。上线后对同一出口 IP 的自动化/人工登录要预留额度。

## 6. 性能（同版本复核，Q-30）

数据集体量：1,006 企业 + 3,002 联系人 + 500 入站（已清理 J24 压测残留公司）。冻结阈值见 `scripts/perf/j24-thresholds.json`。证据：`j25-logs\perf.json`。

| 场景 | 并发 | 样本 | RPS | p50 | p95 | p99 | 错误率 | 结论 |
|---|---|---|---|---|---|---|---|---|
| companies-list | 8 | 6070 | 303.5 | 21ms | 53ms | 88ms | 0% | PASS（SLO 120/400/900） |
| dashboard-overview | 4 | 7672 | 383.6 | 10ms | 17ms | 22ms | 0% | PASS（SLO 150/500/1000） |
| analytics-email | 2 | 5421 | 271.1 | 7ms | 11ms | 13ms | 0% | PASS（SLO 250/800/1500） |
| company-write | 4 | 6311 | 420.7 | 8ms | 17ms | 30ms | 0% | PASS（SLO 200/600/1200） |
| saturation-recovery | 64 → 8 | — | — | — | 901ms → 53ms | 2626ms → — | 受控 503 0.29% | PASS |

与 J24 的差异必须注明：J24 记录时库内残留 3 万条压测公司（60% 写场景未清理），本轮已清理；**两次数值不可直接横比**，但均满足同一套冻结阈值。

## 7. 告警与值守（RUNBOOK 摘要）

| 信号 | 阈值 / 判据 | 首选动作 | 升级 |
|---|---|---|---|
| 5xx 率 | >1% 持续 5 分钟 | 查 `X-Request-Id` 对应日志、DB/Redis 健康 | Lead |
| **401 异常升高** | 任何「容量原因却返回 401」 | 视为缺陷（D-J24-02 已修，若复现即回归） | Lead |
| 503 率 | >5% | 连接池/限流；`node scripts/perf/j24-run.mjs` 复跑对照 | OPS + Lead |
| 连接池 | `hikaricp.connections.active` 长期贴近上限 | 扩容或降并发；查慢 SQL | Lead |
| readiness | 非 UP | 摘流量；查 `db` 组件 | OPS |
| 迁移 Job 退出码 | ≠0 | **阻止新版本上线** | OPS + Lead |
| Outbox 积压 / 死信 | 持续增长 | 查 worker 角色与 Kafka；`--app.role=worker` 日志 | Lead |
| 备份 | 当日无 COMPLETED 记录 | 手工 `POST /api/v1/backups`；查磁盘与 `pg_dump` 路径 | OPS |
| 登录 429 | 集中出现 | 核对出口 IP 与限流额度（IP 维度） | OPS |

值班：OPS 一线（进程/DB/Redis/备份）→ Lead 二线（应用与数据）→ Owner（发布与回滚裁定）。发布窗口、变更单号、值班表由 OPS 在发布前填入。

## 8. 遗留与责任

| 编号 | 事项 | 影响 | 责任 | 计划版本 |
|---|---|---|---|---|
| L1 | J14（IMAP 收件/回复/抑制重检）未交付 | Inbox 不可用；Q-19/Q-21 阻塞；`replies/bounced` 口径受限 | 后端 | 待排 |
| ~~L2~~ | ~~`--app.role=mock-upstream` 启动失败 + Compose healthcheck 路径不一致~~ **已于 J26 关闭**：独立启动源 + 探针改 `/actuator/health` + 采集依赖补齐 | 无（容器态仍并入 L3） | 后端 | 已关闭 |
| L3 | 镜像 digest、Compose 容器态（Q-28）、K8s 演练（Q-29）未执行 | 容器化发布未取证 | OPS | 发布形态确定后 |
| L4 | 外部供应商验收（Q-27）、Kafka 积压指标未执行 | 无对外承诺依据 | Owner / 后端 | 待授权 |
| L5 | ~~`front-vue` 工作区仍有未提交改动~~ **已于 J26 关闭**：106 项改动分类后提交为 `c8c8206`，dist 两次构建哈希一致；67 项本机调试产物经 `.git/info/exclude` 排除、不入库 | 发布基线可复现 | 前端 + Lead | 已关闭 |
| L6 | 平台为 Windows 开发机验证；生产若为 Linux 需复跑一次 smoke 与压测 | 环境差异未知 | OPS + Lead | 发布前 |

## 9. 签署

| 角色 | 姓名 | 结论 | 时间 | 备注 |
|---|---|---|---|---|
| Owner（业务） |  |  |  | C1 对外范围需签字 |
| Lead（技术） |  |  |  | |
| QA |  |  |  | |
| OPS |  |  |  | C2/C3 |

签署状态：**未签署**（本文档只准备材料；不代签、不宣称已发布）。

## 10. 证据索引

`E:\AICache\j25-logs\`：`git-backend.txt`、`git-front.txt`、`jar.txt`、`flyway.txt`、`counts-before.txt`、`smoke.json`、`smoke.mjs`、`backup.json`、`backup.mjs`、`restore.json`、`restore-counts.txt`、`perf.json`、`perf.log`、`chrome-smoke.log`、`backend-prod.log`、`backend-rollback-8081.log`、`rollback-smoke.json`、`rollback-check.txt`。

`E:\AICache\j26-logs\`（本版基线）：`baseline.txt`、`roles-matrix.txt`、`mock-upstream-repro.log`、`role-api.log`、`role-worker.log`、`role-collector.log`、`role-migration.log`、`role-mock-upstream.log`、`backend-verify.log`、`dist-manifest.txt`、`dist-manifest-rebuild.txt`、`chrome-real2.log`。
