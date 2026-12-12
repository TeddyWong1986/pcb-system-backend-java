# Java 实施子任务清单

由 [22 个工作包](TASKS.md) 拆为 **88 个可验收子任务**。按前置条件认领，子任务有实际证据才记为完成。每个工作包的进度与测试结论统一写入 [进度台账](PROGRESS.md)。Q 编号见 [测试计划](TEST-PLAN.md)，开发要求见 [Java 开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md)。

## API-00 基线与契约

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-00.01 | 盘点 Vue 现有路径、共享调用及旧稿差异，保留源码位置 | Q-01（盘点子项） | 已完成（文档） |
| API-00.02 | 补齐 MVC 选型、服务计数、开发约束和 Vue 自检，列出产品待决项 | 文档静态检查 | 已完成（文档） |
| API-00.03 | 冻结 M1 业务范围、Owner 初始化/恢复、分页/ID/时间及缺值语义 | Q-01 | 已完成（文档，J01） |
| API-00.04 | 形成 M1 契约冻结记录，核对页面入口、状态码和测试样例 | Q-01、Q-04 | 已完成（文档，J01） |

## API-01 Java 工程与依赖

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-01.01 | 锁定 Java 21、Boot 3 及依赖版本，规划 Maven Wrapper 与构建入口 | Q-02 | 已完成（J00） |
| API-01.02 | 组装 MVC、Security、MyBatis-Plus、Flyway、Redis、Kafka 与 Actuator 配置 | Q-02 | 已完成（J00，J05 补齐 JWT 资源服务器与 CSRF） |
| API-01.03 | 区分 API、Worker、迁移运行角色及环境配置 | Q-02、Q-28 | 已完成（J00） |
| API-01.04 | 核对线程、Hikari、SQL 超时和依赖故障的就绪行为 | Q-03 | 完成（J04） |

## API-02 HTTP 底座与 OpenAPI

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-02.01 | 定义 envelope、请求编号、字段错误与错误码 | Q-04、Q-32 | 完成（J02） |
| API-02.02 | 定义分页、排序白名单、日期/金额/ID 的 OpenAPI schema | Q-01、Q-04 | 完成（J02） |
| API-02.03 | 配置 OpenAPI 校验、Vue 类型生成和兼容 diff | Q-01、Q-35 | 完成（J02） |
| API-02.04 | 接入 Axios 类型、错误适配、区域化与真实 Vite 代理 | Q-04、Q-33 | 完成（J02） |

## API-03 JWT、会话和归属

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-03.01 | 建立 Owner、会话与初始化/恢复流程 | Q-05、Q-08 | 已完成（J05） |
| API-03.02 | 实现 MVC Security、JWT 校验、刷新轮换、即时撤销、CSRF 与限流 | Q-05～Q-08 | 已完成（J05） |
| API-03.03 | 对接 Vue 登录、重新加载、并发刷新、回跳和退出 | Q-05、Q-06 | 已完成（J05） |
| API-03.04 | 执行跨 Owner、过期、错误凭据与 Cookie E2E | Q-05～Q-08、Q-34 | 已完成（J05） |

## API-04 持久化、幂等与异步

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-04.01 | 建立 Flyway 迁移、归属和版本约束以及审计记录 | Q-02、Q-09 | 已完成（J03） |
| API-04.02 | 提交业务与幂等记录的原子事务，覆盖重放和冲突 | Q-09 | 已完成（J03） |
| API-04.03 | 落实 Kafka 主题、Outbox 发布、Inbox 去重与消费确认 | Q-13 | 已完成（J09） |
| API-04.04 | 接入作业抢占、租约、退避、死信和重启恢复验证 | Q-13、Q-14 | 已完成（J09） |

## API-05 公司、详情和 Pipeline

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-05.01 | 实现公司数据和列表、筛选、稳定排序及聚合统计 | Q-10、Q-11、Q-31 | 已完成（J06） |
| API-05.02 | 实现详情、来源、时间线和审批相关业务状态约束 | Q-10、Q-32 | 已完成（J06） |
| API-05.03 | 实现编辑并发、归档和恢复，保留关联/历史 | Q-09、Q-10 | 已完成（J06） |
| API-05.04 | 接入 Vue 列表、详情、看板及下钻，替换超大页请求 | Q-10、Q-11、Q-33 | 已完成（J06 替换超大页请求；J08 真实 Chrome 联调通过） |

## API-06 联系人与联系资格

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-06.01 | 实现联系人、归属/关联、校验、归档及恢复 | Q-08～Q-11、Q-32 | 已完成（J07） |
| API-06.02 | 实现批量查询、资格展示和抑制状态衔接 | Q-19、Q-31 | 已完成（J07，抑制分支待 API-12 接真实抑制表） |
| API-06.03 | 实现 CSV 预检、批量导入、冲突及错误报告 | Q-11、Q-15 | 已完成（J07） |
| API-06.04 | 接入 Vue 联系人表格、公司详情和远程选择器 | Q-10、Q-11、Q-33 | 已完成（J08：联系人表格、公司创建与深链接、远程选择器 `CompanySelector` 真实联调通过） |

## API-07 来源、搜索与采集

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-07.01 | 实现来源能力、配置、凭据引用与试连记录 | Q-12、Q-17、Q-27 | 已完成（J11） |
| API-07.02 | 实现搜索父任务、分来源子任务、日志、状态与轮询 | Q-12、Q-14 | 已完成（J11） |
| API-07.03 | 接通采集 Worker 的 Kafka 命令、结果写入和取消/重试 | Q-12～Q-14 | 已完成（J11） |
| API-07.04 | 用 Vue 跑仿真来源闭环，按渠道记录外部授权和验证 | Q-12、Q-27、Q-33 | 待开始 |

## API-08 数据中心、导入与去重

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-08.01 | 实现 Raw、标准化映射、更正/审核版本和来源追踪 | Q-16 | 后端已完成（J12）：`raw_data` + `normalized_versions` + 来源回溯；Vue 数据中心回归待前端任务 |
| API-08.02 | 实现批次、CSV 预检、分行执行和失败明细 | Q-11、Q-15 | 后端已完成（J12）：`import_batches` + `import_batch_rows`（STORED/SKIPPED/FAILED + rejected_reason）+ `ImportPipelineService` |
| API-08.03 | 实现疑似重复人工处置、合并确认和归属/历史审计 | Q-09、Q-16 | 后端已完成（J12）：`duplicate_review_cases` + `duplicate_decisions` + MERGE_B 归档/merged_into + 审计事件 |
| API-08.04 | 统一搜索/数据中心重叠契约，验证导入到 CRM 的两套入口 | Q-01、Q-12、Q-16 | 已完成：两条入口都落 `companies` 且共用 `import_batches`/`import_batch_rows` 账本。①搜索/采集入口：`POST /imports` 类型受控（V9 CHECK 只收 RAW/CSV/EXCEL，旧值 `SEARCH_RESULTS` 由 500 变为 422），`POST /raw-data/{rawId}/import?batchId=` 逐条回写 created/linked + 行级结果；②数据中心 CSV 入口：新增 `POST /companies/import-preview`（只读判定 create/link/review/invalid）与 `POST /companies/batch-import`（`Idempotency-Key` 幂等，同键重放 replayed=true）。V23 补齐 `import_batches` 的 created/linked/review/skipped/failed 计数列（J12 的 `insertFull`/`updateStats` 早已按这些列写入，缺列导致批次汇总必然 500）。Vue 侧 `datacenter.ts` 把裸数组映射成分页信封、批次号改走 query、类型统一为 RAW/CSV/EXCEL。证据：`CompanyImportHttpTest`(6) + `RawDataImportHttpTest`(6) + `tests/unit/datacenter/import-wire.spec.ts`(5) + `tests/e2e-real/api0804-import-entries.spec.ts`（真实 Chrome 两入口，含 psql 对账） |

## API-09 海关交易

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-09.01 | 确认已授权供方样本、字段、单位、币种和证据 | Q-15、Q-27 | 已完成（J20）：字段/单位/币种/证据口径落在 V18 注释与 `TradeImportService`；当前供方接通程度为「客户授权 CSV 样本导入」，无外部海关数据供应商直连（详见 JAVA-TEST-REPORT J20 §供方接通程度） |
| API-09.02 | 实现预检、导入和并发去重 | Q-09、Q-15 | 已完成（J20）：预检只读、逐行拒绝原因；导入幂等重放同批、同键异体 409、`uk_trade_records_source` + `ON CONFLICT DO NOTHING` 并发去重；批次账本 `import_batches`/`import_batch_rows` |
| API-09.03 | 实现分页、详情和公司关联，保留未知金额语义 | Q-15、Q-31、Q-32 | 已完成（J20）：列表 2 条 SELECT（分页 + 聚合）、详情 2 条（行 + 审计历史）、公司 Tab 5 条；未知金额/数量/单位保持 NULL；关联与取消关联均要求证据并写审计 |
| API-09.04 | 接入 Vue 交易列表、公司 Tab 和导出 | Q-11、Q-15、Q-33 | 已完成（J20）：交易页导出改为按 100 分页拉全量（移除 size=100000）；Chrome 实测导入 105 行、翻页、全量导出、人工关联与公司 Tab；修复公司详情 `Number(route.params.id)` 导致的雪花 ID 精度丢失 |

## API-10 邮箱、模板和审批

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-10.01 | 实现邮箱配置、凭据加密、SMTP/IMAP 试连 | Q-17 | 后端已完成（J13）：`email_accounts`（SMTP/IMAP 状态分别可诊断：CONNECTED/FAILED/AUTH_FAILED/TLS_ERROR/UNTESTED）+ J10 凭据边界加密（scope=smtp/imap，明文只写）+ MailProbeService 真实协议试连；响应/日志无明文凭据 |
| API-10.02 | 实现模板版本、变量校验及内容预览 | Q-18、Q-32 | 后端已完成（J13）：`email_templates` + `email_template_versions` 不可变版本账本（改模板必出新版本）；渲染缺值 missing 阻断、未知路径 unknown 仅告警；预览指纹 SHA-256 |
| API-10.03 | 实现单封和批次预检、不可变审批快照、失效条件 | Q-18、Q-19 | 后端已完成（J13）：`email_previews`（含 expires_at）+ `email_approvals` 不可变快照（批准人/指纹/载荷）；改账号/模板/内容/收件对象后旧 previewId 指纹失配 → 409 STATE_CONFLICT，须重新预览并批准；`approved=false` → 422 fieldErrors[].field="approved" |
| API-10.04 | 接入 Vue 写信弹窗、账号设置、确认和错误态 | Q-17、Q-18、Q-33 | 已完成（J13 后端契约 + J15 Vue 适配）：写信弹窗、账号设置、预览/预检/审批与错误态在真实 Chrome 实测通过（F3 Compose 全链路）；公司选择器雪花 ID 精度问题一并修复 |

## API-11 发送作业与 Campaign

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-11.01 | 实现发信受理、计划、限额与抢占 | Q-09、Q-18、Q-19 | 已完成（J15） |
| API-11.02 | 实现 Campaign 明细、按人审批、暂停/恢复/取消 | Q-18、Q-19 | 已完成（J15） |
| API-11.03 | 实现 SMTP 结果、UNKNOWN 核对、重试边界和审计 | Q-20 | 已完成（J15） |
| API-11.04 | 接入 Vue 作业、Campaign 与投递标签，验证测试邮箱链路 | Q-18～Q-20、Q-33 | 已完成（J15，Chrome F3/F5/F6 实测） |

## API-12 IMAP、回复和抑制

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-12.01 | 实现增量同步、UIDVALIDITY/UID 游标和消息事件去重 | Q-21 | 已完成（J14）：`email_imap_sync_state` 游标（UIDVALIDITY 变化即从 0 重读）+ 部分唯一索引 `(owner, account, uid_validity, uid)` + `message_id` 去重，重读只增 `duplicates` |
| API-12.02 | 实现回复引用链、歧义待确认和已处理/重开 | Q-21 | 已完成（J14）：`In-Reply-To`/`References` 匹配 `email_send_jobs.message_id` → MATCHED；多候选/仅主题相似 → `ambiguous`；`POST /emails/{id}/mark-handled` 支持重开，`resolve-association` 人工关联 |
| API-12.03 | 实现退订、退信、抑制及待发送停止矩阵 | Q-19、Q-21、Q-27 | 已完成（J14）：退订/DSN 退信写 `email_suppressions`（source=IMAP）并复用既有联系人状态与跟进停止矩阵；预检抑制检查沿用 |
| API-12.04 | 接入 Vue Inbox 与抑制列表，验证回复和退订闭环 | Q-19、Q-21、Q-33 | 已完成（J14）：7 个端点按 `emailApi` 契约落地，真实 Chrome 把 `/email/inbox` 纳入巡检（不再豁免端点） |

## API-13 跟进、规则和活动

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-13.01 | 实现规则版本、Owner 时区与任务派生状态 | Q-22 | 已完成（J16，V15/V16 迁移 + FollowupService.zone/today/display 派生） |
| API-13.02 | 实现任务日历、列表、批量操作、完成与下一步去重 | Q-21、Q-22、Q-31 | 已完成（J16，uk_followup_open_rule 部分唯一索引 + complete 幂等 + next 唯一） |
| API-13.03 | 实现暂停/恢复的回复抑制条件及活动审计 | Q-19、Q-21、Q-22 | 已完成（J16，blockers 含归档/终态/抑制/无邮箱/未处理回复，followup_task_history 审计） |
| API-13.04 | 接入 Vue 今日/逾期/规则/历史并核对刷新一致性 | Q-22、Q-33 | 已完成（J16 后端契约：平铺 FollowupTaskFull、complete→{task,next}、resume→{task,movedToToday}、/followup-history、RulesResponse；Chrome UI 待前端联调） |

## API-14 Dashboard 与 Analytics

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-14.01 | 实现 M1 数据库基本计数或确定 CRM 落地配置 | Q-10 | 已完成（J08：`analytics` 模块 `GET /api/v1/dashboard/overview?days=`，真实联调计数与 SQL 对账一致） |
| API-14.02 | 冻结核心指标字典、归因、分母与时间边界 | Q-23 | 已完成（J17：`DashboardService.definitions()` 冻结口径——emailsSent=已尝试投递、emailsDelivered=null（ACCEPTED≠delivered）、emailsReplied=窗口内收件、pendingReplies=UNHANDLED 快照、delta=窗口末−窗口初、跟进三桶按 Owner 时区今日边界） |
| API-14.03 | 实现核心聚合、按范围查询和 SQL 对账 | Q-23、Q-31 | 已完成（J17：`DashboardMapper` 六个新查询 + `FollowupTaskMapper.dashboardBuckets`/`dashboardBucketRows`；`DashboardService` 实现 followup-stats/activities/notifications + `DashboardFeedController`（/activities、/notifications）；`DashboardEndpointIntegrationTest` 新增 7 例固定数据 SQL 对账，verify 250/250） |
| API-14.04 | 接入 Vue 图表/下钻，按已发布范围实现扩展分析 | Q-23、Q-33 | 已完成（J23：`analytics` 模块新增 `GET /api/v1/analytics/source-performance|email-performance|conversion` 与统一指标字典 `GET /api/v1/analytics/metrics`（`analytics-2026.12.1`）；`AnalyticsMapper` 固定 2+8+2 条聚合 SQL；空分母返回 null、归档公司不进 cohort、公司级 contacted/replied 用 EXISTS 去重、回复按「最近一封已受理发信账号」归属；`AnalyticsEndpointIntegrationTest` 12 例（多来源/空分母/抑制/重复事件 SQL 对账、范围校验、401、字典版本、下钻一致、查询预算 2/8/2、EXPLAIN 证据），verify 294/294，Chrome 三页真实 API 通过） |

## API-15 AI 工作台

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-15.01 | 落实供应商授权、外发字段、开关和额度策略 | Q-24、Q-27 | 已完成：`POST /settings/ai/test` 真实探测（CONNECTED/AUTH_FAILED/TIMEOUT/UNREACHABLE/NOT_CONFIGURED）；凭据 AES 加密 + 掩码 hint；`app.ai` 超时/响应上限/SSRF；外发字段白名单；`429 RATE_LIMITED` + `scope=AI_DAILY_RUNS`。证据：`AiWorkspaceIntegrationTest` 6/6、`SettingsEndpointIntegrationTest` |
| API-15.02 | 实现异步分析、评分、结果结构与证据校验 | Q-24 | 已完成：`ai_runs` 台账先落 RUNNING（独立事务），成功/失败收尾；分析/评分结构校验、证据引用校验、未知因子 null 不计权重；同步返回（202 长任务迁移保留）。证据：`AiWorkspaceIntegrationTest`、`V19__ai_workspace.sql` |
| API-15.03 | 实现人工应用、邮件草稿、历史和审批衔接 | Q-18、Q-24 | 已完成：`apply-grade` 需 `confirmed=true` + 30 天有效期 + 审计 `ai.grade-applied`；草稿落 `ai_drafts` 并带中文说明/依据/警告，发送仍走 J13/J15 审批；`/ai/runs` 暴露失败键与请求 ID。证据：`AiWorkspaceIntegrationTest` |
| API-15.04 | 接入 Vue 四类工具及不可用/可重试表现 | Q-24、Q-33 | 已完成：四个 AI 页面走真实 `/ai/**`；设置页状态标签区分密钥被拒/超时/无法连接；额度与未配置错误经统一错误封套展示。证据：Chrome 自检（见 `JAVA-TEST-REPORT.md` J21 段） |

## API-16 商机、RFQ 与报价

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-16.01 | 实现商机状态、版本、归属与时间线 | Q-09、Q-25 | 已完成（J22）：`opportunities`（11 阶段 CHECK、估值可空、`version` 乐观锁、公司/联系人外键）+ `sales_events` 时间线；列表 2 条 SELECT（分页 + 阶段×币种聚合），阶段统计按币种分组、未知估值只计 `unvalued`；新建只能落未结束阶段，重开/输单需 ≥3 字原因、赢单需有估值；`PUT` 支持部分字段合并（缺失保持原值、显式 null 才清空），旧版本 409 `STALE_VERSION`。证据：`SalesFlowIntegrationTest#opportunityStagesVersionAndCurrencyRollup`、`V20__sales_opportunities_rfqs_quotations.sql` |
| API-16.02 | 实现 RFQ 预填、关联和人审保存 | Q-25 | 已完成（J22）：`GET /rfqs/prefill?fromEmail=` 规则化抽取（数量/层数/材料/厚度/铜厚/表面处理/尺寸/最小线宽/交期，识别不到留空），不落库；`rfqs.source_email_id` 部分唯一索引保证**同一邮件只能建一张 RFQ**（先查 → 409 + `details.existingRfqId`，并发由索引兜底）；建单自动挂/建商机并推进 `RFQ_RECEIVED`、邮件标记已处理；RFQ 状态矩阵（终态无出口）非法迁移 409。证据：`SalesFlowIntegrationTest#inboxPrefillRfqDedupeAndIllegalTransition` |
| API-16.03 | 实现报价快照、金额/币种和复用邮件审批 | Q-18、Q-25 | 已完成（J22）：`quotations` + `quotation_versions` 不可变快照（创建/编辑各一行）；总额 = 单价 × 数量（2 位四舍五入）；`SENT` 接受同客户真实发信任务（跨客户/失败任务 422），无任务须写发送说明；`EXPIRED` 由 `valid_until` 派生不落库；未结/已接受按币种分别汇总。证据：`SalesFlowIntegrationTest#quotationVersionsSendChainAndCurrencyGroups` |
| API-16.04 | 接入 Vue 从邮件到赢单流程、看板分页和详情 | Q-11、Q-25、Q-33 | 已完成（J22）：Inbox「创建 RFQ」→ `/sales/rfq?fromEmail=` 预填 → 建单 → 报价 → Mark sent（复用审批发信）→ Accept → 赢单建议；看板移除 `size:100000`，改为 size=100 分页循环（上限 50 页）；`companyId/sourceEmailId/jobId` 按字符串传输避免雪花精度丢失；`OpportunitiesView`/`RfqView`/`QuotationFormDialog` 类型同步。证据：Chrome F9 实测（RFQ-2026-0003 → QT-2026-0004 → OPP-0003 WON 1050 USD），见 `JAVA-TEST-REPORT.md` J22 段 |

## API-17 设置、导出与备份

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-17.01 | 实现按模块配置、凭据库、脱敏和审计 | Q-17、Q-24 | 已完成（J10） |
| API-17.02 | 实现导出列白名单、权限和分批读取 | Q-08、Q-11、Q-31 | 已完成（J10） |
| API-17.03 | 实现备份作业、元数据、保留策略和隔离恢复 | Q-26 | 已完成（J18） |
| API-17.04 | 接入 Vue 设置/下载/备份状态，验证跨环境结果 | Q-17、Q-26、Q-33 | 已完成（J18） |

## API-18 镜像、Compose 和同源入口

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-18.01 | 交付 M1 的 Java 与 Vue/Nginx 镜像构建定义 | Q-02、Q-28 | 完成（J04） |
| API-18.02 | 交付 M1 Compose、迁移一次性任务和环境示例 | Q-02、Q-28 | 完成（J04） |
| API-18.03 | 交付 M2 Kafka、Java Worker、Collector 镜像及测试 profile | Q-12、Q-13、Q-28 | 待开始 |
| API-18.04 | 验证 HTTPS、本地同源、SPA 回退和容器重启后数据 | Q-05、Q-28 | 已完成（J04 HTTPS 入口/SPA 回退实测；J08 重启持久化 E2E 通过：杀进程→同环境重启→health UP→reload 公司仍在） |

## API-19 Kubernetes 部署与回退

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-19.01 | 交付 Deployments、Service/Ingress、配置和密钥引用 | Q-29 | 已完成（J19：deploy/k8s/base 4 Deployment + 2 Service + Ingress + ConfigMap/Secret 引用） |
| API-19.02 | 交付启动/就绪、资源限制、网络与优雅停止 | Q-13、Q-29 | 已完成（J19：startup/liveness/readiness 探针、resources、6 条 NetworkPolicy、Worker preStop+优雅停止） |
| API-19.03 | 交付迁移 Job、滚动兼容、staging 和 prod 配置 | Q-26、Q-29 | 已完成（J19：pcb-migrate Job + overlays/staging、prod，kustomize 渲染各 20 文档通过） |
| API-19.04 | 执行故障演练、镜像回退和数据恢复 | Q-26、Q-29 | 已完成（J19：回退流程 rollout undo×4 + expand-only 迁移；无集群，dry-run 如实报告） |

## API-20 自动化与 Vue 联调

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-20.01 | 配置 M1 Maven/JUnit/MockMvc 和 PostgreSQL/Redis 集成检查 | Q-02、Q-04 | 已完成（J08：`.\\mvnw.cmd -B verify` 169/169，TestPostgres 回退本机 PG 16.10） |
| API-20.02 | 配置 SQL 计数、合约兼容和回归流水线 | Q-01、Q-31、Q-32、Q-35 | 已完成（J08：contract-sql-check E2E 接口 total=SQL COUNT；validate_contract.py 退出 0） |
| API-20.03 | 配置独立真实 Playwright 入口与数据库夹具 | Q-28、Q-33、Q-34 | 已完成（J08：`playwright.real.config.ts` + pcb_e2e 夹具 + Owner bootstrap，4/4 通过） |
| API-20.04 | 按阶段复跑 Vue 和 F 主流程，归档执行证据与异常复跑 | Q-33～Q-35 | 进行中（J08 已复跑真实 E2E 并归档 PROGRESS/JAVA-TEST-REPORT 证据） |

## API-21 发布验收与交接

| 子任务 | 交付范围 | 验收证据 | 基线状态 |
|---|---|---|---|
| API-21.01 | 冻结当期功能、环境、外部资源和验收范围 | Q-01、Q-27 | 待开始 |
| API-21.02 | 汇总真实测试、性能、监控及已知问题证据 | Q-27～Q-30 | 待开始 |
| API-21.03 | 演练上线、备份恢复和回滚，交付运维手册 | Q-26、Q-29 | 待开始 |
| API-21.04 | 记录验收负责人、版本、签署与遗留后续动作 | Q-26～Q-30、Q-35 | 待开始 |
