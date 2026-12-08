# Vue 与 Java 联合自检

适用于每个触及 Vue 行为的工作包。以 [Vue 进度](../../front-vue/docs/VUE-PROGRESS.md)、[Vue 测试报告](../../front-vue/docs/VUE-TEST-REPORT.md)、[UI 约束](../../front-vue/docs/UI-DESIGN-SYSTEM.md) 和 [Vue 原任务书](../../ui/VUE-IMPLEMENTATION-TASKS.md) 为参考。当前执行结果记于 [进度记录](PROGRESS.md)。

## 前端完成标准

| 项目 | 联合自检要求 |
|---|---|
| 命令 | 在 `front-vue` 跑 `npm.cmd run typecheck`、`npm.cmd run test`、`npm.cmd run build`、`npm.cmd run check:no-mock`、`npm.cmd run check:bundle`、`npm.cmd run i18n:check`。`build` 已包含类型检查，同一次跑过可复用同一份证据。Mock E2E 使用现有 `npm.cmd run test:e2e`。 |
| 交互 | 相关页面应有 Loading / Empty / Error + Retry，轮询失败保留上一帧并提示过期。确认归档、合并、取消和发送操作均有反馈。测试服务器 422、409、401、503 对 UI 的实际影响与后端响应一致。 |
| 语言和可访问性 | 英文、简体中文错误键完整，未知键有可理解兜底。相关页面检查可访问名称、键盘、焦点回归和 axe critical/serious；覆盖 1440、1024、768、390px 的页面级溢出。 |
| 控制台和数据 | 相关真实 API 页面应无未处理错误或 Vue 警告。检查表格筛选、导出、深链接和刷新后的关联一致性；数据源未配置时显示相应能力状态。 |
| 路由 | 现有 T20 的自动冒烟清单位于 `tests/e2e/pages.ts`，与 `src/router/routes.ts` 存在同步事项。每批按实际路由清单对照，区分生产页面、dev gallery、待上线页面。 |
| 报告 | 记录页面、F/V/Q 编号、合约版本、真实 API 请求 ID、输入场景和截图/trace 等证据。前端实现发生变更时补录 `VUE-PROGRESS.md` 和 `VUE-TEST-REPORT.md`。 |

## 真实 API 自检入口

1. 启动 Compose 测试环境、确认 Flyway 迁移并载入隔离夹具。用两个测试 Owner 检查数据归属。使用 HTTPS 同源地址验证 JWT 刷新 Cookie，固定时钟或测试时区，使用真实 PostgreSQL。
2. Vue 构建设置 `VITE_USE_MOCK=false`，扫描产物，再通过同源入口检查 `/api/v1`。在 Playwright 中观察真实请求及响应，与 API 请求 ID 和重启后的持久化结果核对。每个测试进程使用与 Mock 套件分离的地址、夹具和产物目录。
3. 计划入口为 `npx playwright test -c playwright.real.config.ts`，由 API-20 创建。现有 Mock 的 DevBanner、重置和 fail-all 开关只在 Mock 项目使用。真实套件用隔离数据库数据、仿真上游和预发故障场景达成相同断言。鉴权、核心流程、失败态应核对实际网络响应。
4. Chromium 按发布批次跑全部纳入流程。Firefox/WebKit 在目标客户浏览器范围内跑登录/刷新、深链接、下载、关键写入，报告实际浏览器矩阵。对 F1～F10 的旧历史记录沿用其实际运行环境。

## F1～F10 与真实用例对应

| Vue 流程 | 真实阶段与 Q 编号 | 真实链路重点 |
|---|---|---|
| F1 Dashboard 下钻 | M1/M3，Q-05、Q-10、Q-23 | 登录、真实数据库计数、国家筛选和跳转保留 |
| F2 搜索导入和合并 | M2，Q-12、Q-15、Q-16 | Kafka 作业、结果、预检和合并可读回 |
| F3 公司联系人和发信 | M1 基础 / M3 发信，Q-10、Q-18 | CRM 持久化，批准后作业所示 SMTP 接受 |
| F4 收件回复与暂停恢复 | M3，Q-19、Q-21、Q-22 | 实际 IMAP、已处理与停止矩阵 |
| F5 确认退订和抑制 | M3，Q-19、Q-21 | 抑制提交后执行前复查，测试邮箱无邮件 |
| F6 Campaign 暂停恢复 | M3，Q-18、Q-19 | 逐目标审批和审批后状态变化 |
| F7 跟进完成与下一任务 | M3，Q-22 | 并发提交时下一任务只生成一次 |
| F8 AI 评分确认 | M4，Q-24 | 证据、人工批准与版本 |
| F9 RFQ 到报价赢单 | M4，Q-18、Q-25 | 状态与归属一致，发信复用审批 |
| F10 AI 设置关闭及恢复 | M4，Q-24、Q-27 | 未配置提示及授权能力接通 |

## 测试结果记录

每次使用「通过 / 失败 / 未执行 / 阻塞 / 不适用」。用例首次失败且复跑通过时保留两条记录；记录超时及运行参数。前端证据分为现有报告、当前 Mock 测试、真实 Vue ↔ Java E2E 与真实外部验证，分别归档。实际业务库经隔离后用于真实 E2E，供应商仿真的状态测试注明仿真范围。

| 任务 / 用例 | 模式 / 浏览器 | 前后端版本 / 契约 | 命令 / 退出码 | 通过 / 总数 | 状态及未覆盖 | 证据 |
|---|---|---|---|---|---|---|
| API-xx.yy / Q-xx、Fxx 或 V-xx | Mock 或真实 API / 浏览器版本 | 待填 | 待填 | 待填 | 待填 | 请求 ID、测试报告、截图或 trace |
