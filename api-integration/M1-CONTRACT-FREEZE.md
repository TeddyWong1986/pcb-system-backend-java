# M1 范围与接口契约冻结记录

对应子任务 **API-00.03**（冻结 M1 业务范围、Owner 初始化/恢复、分页/ID/时间及缺值语义）与 **API-00.04**（形成 M1 契约冻结记录，核对页面入口、状态码和测试样例），由 J01 交付。

本文件是 J02（HTTP 底座与 OpenAPI）、J05（认证）、J06（公司）、J07（联系人）、J08（M1 联调）的**输入基线**。冻结结论一经写入，后续编号只能按 §9 的变更流程调整，不得在实现中静默改写。

- 依据优先级：[需求复核登记册](../../docs/REQUIREMENTS-REVIEW.md) → [PRD](../../docs/PRD.md) → [API 对接规范](API-CONTRACT.md) → 本文件 → Vue 现状。
- 取证基线：`front-vue` 源码 HEAD `4683dad`，Vue 13 个 API 模块 / 163 调用点 / 157 条 Method + 路径（见 [接口盘点](ENDPOINT-INVENTORY.md)）。
- 本文件只冻结**范围与语义**，不冻结 OpenAPI 文档。可机器校验的 `contracts/openapi/pcb-v1.yaml` 由 J02 按本文件生成，并由 CI 与本文件比对。

---

## 1. M1 业务范围

M1 的门槛（[TASKS.md](TASKS.md) 里程碑表）：*Playwright 新建公司和联系人、刷新及重启后读取真实存储，鉴权、过期、分页、同源代理、并发和无 Mock 构建通过*。

因此 M1 只覆盖**「登录 → 公司 → 联系人」**这一条纵向切片，加上使该切片可验证的最小 Dashboard 计数。

| 页面（Vue 路由） | 路由文件位置 | M1 交付能力 | 归属 |
|---|---|---|---|
| `/login` | `front-vue/src/router/routes.ts`（`login`） | 登录、CSRF 取令牌、退出、刷新后会话恢复 | API-03 / J05 |
| `/dashboard` | 同上（`dashboard`） | 真实数据库基础计数（公司、联系人、新增线索、合格线索）；未接入指标按已冻结能力状态展示 | API-14 部分 / J08 |
| `/crm/companies` | 同上（`companies`） | 公司列表、筛选、排序、分页、新建、归档 | API-05 / J06 |
| `/crm/companies/:id` | 同上（`companyDetail`） | 公司详情、编辑（版本冲突）、归档/恢复、联系人页签、来源页签、时间线页签 | API-05、API-06 / J06、J07 |
| `/crm/contacts` | 同上（`contacts`） | 联系人列表、筛选、新建、编辑、归档/恢复、CSV 预检与批量导入 | API-06 / J07 |

**M1 明确不含**（页面保留但按「能力未接入」状态呈现，不得用假数据填充）：

- `/crm/pipeline`、`/crm/trade-records`、`/crm/timeline`（M2/M3）
- `/lead-generation/*`（M2，API-07/08）
- `/data-center/*`（M2，API-08）
- `/email/*`、`/followup/*`（M3，API-10～13）
- `/ai/*`（M4，API-15）、`/sales/*`（M4，API-16）、`/analytics/*`（M4，API-17）

**页面入口约束**：每个 M1 页面上的按钮必须落到 §4 的已冻结接口。未冻结能力对应的按钮在 M1 阶段禁用并标注能力状态，不得保留「点击后无请求」或「请求到 501」的装饰性入口（[PRD](../../docs/PRD.md) §17 要求）。

---

## 2. 冻结决策（D-M1-xx）

### 2.1 身份、归属与 Owner 初始化

| 编号 | 决策 | 理由 / 来源 |
|---|---|---|
| **D-M1-01** | V1 只有单一角色 `OWNER`；`users` 表保留 `owner_id` 归属列，但 M1 不做多租户隔离，所有资源归属同一 Owner | PRD §18 明确 V1 不做 SaaS 多租户；TBD-02 |
| **D-M1-02** | **不在迁移、种子脚本或文档中写入任何默认管理员密码**。Owner 由部署者通过显式命令（J05 交付 `--init-owner` 入口或等价环境变量）创建，密码走强哈希，不回显、不落日志 | [SECURITY](../../docs/SECURITY.md)：不得默认匿名或自动生成管理员密码；TBD-02 |
| **D-M1-03** | 恢复方式（忘记密码）M1 **不提供自助入口**，仅提供运维侧重置命令；公开找回流程不在 M1 范围 | SECURITY 列为 TBD-02；M1 门槛不涉及 |
| **D-M1-04** | 测试环境使用测试夹具 Owner（固定邮箱 + 从环境变量读取的密码），该密码不得与任何生产凭据相同，且不出现在仓库文本中 | Q-05、Q-10 需要可重复登录 |

### 2.2 ID、时间与金额

| 编号 | 决策 | 理由 / 来源 |
|---|---|---|
| **D-M1-05** | **传输层资源 ID 一律为不透明字符串**。公司 `id`、联系人 `id`、`companyId`、`mergedInto`、各类外键在 JSON 中均为 `string`；数据库可用 `bigint`，序列化为十进制字符串 | [API-CONTRACT](API-CONTRACT.md) §1「类型收口」；避免 `Number(id)` 在超 JS 安全整数时截断 |
| **D-M1-06** | 时刻字段一律 ISO 8601 带偏移、UTC 输出（`2026-12-07T09:53:38Z`）；数据库 `timestamptz`；纯日期字段 `YYYY-MM-DD` | 同上 |
| **D-M1-07** | **Vue 侧两处不一致以服务端为准**：公司时间字段 Vue 现为 `string`（正确），联系人 `createdAt/updatedAt` 现为 `number`（epoch 毫秒，需改）；联系人 `id` 现为 `"CT-n"` 字符串（形态需改为服务端不透明 ID）；公司 `id` 与 `companyId` 现为 `number`（需改为 `string`） | `front-vue/src/types/crm.ts`、`src/api/modules/companies.ts:36-50`；改动落在 J06/J07 允许的 Vue 范围内 |
| **D-M1-08** | 金额为十进制字符串 + 独立币种字段；未知为 `null`，不得用 `0` 或 `''` 冒充 | `front-vue/src/types/crm.ts` 文件头约定；TBD-28 |
| **D-M1-09** | 空值语义：未知/未采集 = `null`；「已确认没有」用业务枚举表达（如 `NO_EMAIL`）；空集合 = `[]`；不得用 `0`、`''`、`'N/A'` 代替 `null` | Q-32 |

### 2.3 分页、排序与筛选

| 编号 | 决策 | 理由 / 来源 |
|---|---|---|
| **D-M1-10** | `page` 从 1 起；服务端默认 `size=20`；**上限 100**，超过返回 `422 / PAGE_SIZE_EXCEEDED`；返回 `{records,total,page,size}` | API-CONTRACT §1 |
| **D-M1-11** | Vue 页面自带 `size:10`，M1 保持前端显式传 10（不改服务端默认），使现有页面行为不变 | `CompaniesView.vue:204`、`ContactsView.vue:205`、`CompanyContactsTab.vue:103` |
| **D-M1-12** | **两处 `size: 100000` 全量拉取必须在 M1 内消除**：`CompaniesView.vue:340`、`ContactsView.vue:356` 的导出口径改为分页遍历或服务端导出（导出接口归 API-17/J17，M1 阶段先改成分页遍历，保证不触发 422） | API-CONTRACT「大分页」；Q-11 |
| **D-M1-13** | `sort` 形如 `field,asc|desc`，字段走**白名单**，未知字段返回 `422 / UNSUPPORTED_SORT`；同值行以主键升序作为并列次序，保证分页稳定 | API-CONTRACT §1；Q-11 |
| **D-M1-14** | 公司可排序白名单（与 Vue 表头一致）：`companyName`、`countryCode`、`contacts`、`leadGrade`、`leadStatus`、`source`、`lastContactAt`、`nextFollowupAt`。默认 `companyName,asc` | `CompaniesView.vue` 表头 |
| **D-M1-15** | 联系人可排序白名单：`fullName`、`companyName`、`jobTitle`、`email`、`emailStatus`、`source`。默认 `fullName,asc` | `ContactsView.vue` 表头 |
| **D-M1-16** | 筛选参数名沿用 Vue 现状：公司 `keyword`、`country`（映射列 `country_code`）、`industry`、`companyType`、`grade`、`status`、`source`、`archived`；联系人 `keyword`、`companyId`、`jobTitle`、`status`、`source`、`contactability`、`archived` | 接口盘点；`ENDPOINT-INVENTORY.md` |
| **D-M1-17** | 特殊枚举值：`grade=UNKNOWN` 表示「无评级」（`lead_grade IS NULL`）；`jobTitle=OTHER` 表示「不在职位清单内」；`status=NONE`（联系人）表示「无邮箱」。空字符串参数一律视为未传 | `mock/handlers/crm.ts` 既有语义 |

### 2.4 并发、幂等与归档

| 编号 | 决策 | 理由 / 来源 |
|---|---|---|
| **D-M1-18** | 公司与联系人**都有 `version`**（整数，从 1 起）。更新请求必须带 `version`，服务端以 `id + owner_id + version` 条件更新；不匹配返回 `409 / STALE_VERSION`，`details.currentVersion` 带当前值 | API-CONTRACT §1；Q-09 |
| **D-M1-19** | **归档 = 软删除**：置 `archived`、`archived_at`、`archived_by`、`archive_reason`；列表默认排除归档，`archived=1` 才返回归档集合；对归档记录的写操作返回 `409 / COMPANY_ARCHIVED` 或 `409 / CONTACT_ARCHIVED`；跨归属与不存在统一 `404 / NOT_FOUND` | `mock/handlers/crm.ts:199-215`；API-CONTRACT 404 规则 |
| **D-M1-20** | 归档公司时**停止其未完成跟进任务**，响应返回 `stoppedTasks`（整数）。M1 尚无跟进表，固定返回 `0`，字段保留 | `CompanyArchiveResult`；J13 接管真实计数 |
| **D-M1-21** | M1 唯一的幂等操作是 **`POST /contacts/batch-import`**，使用 `Idempotency-Key`，作用域 `ownerId + operationId + key`，窗口 ≥72h；同键同体返回原结果并带 `replayed: true`，同键异体 `409 / IDEMPOTENCY_CONFLICT` | API-CONTRACT §1；Q-09 |
| **D-M1-22** | 联系人「同公司内邮箱唯一」为业务约束，冲突返回 `409 / DUPLICATE_CONTACT_EMAIL`；公司「域名唯一」返回 `409 / DUPLICATE_DOMAIN` | `mock/handlers/crm.ts:728-730`、`:170` |

### 2.5 传输与错误

| 编号 | 决策 | 理由 / 来源 |
|---|---|---|
| **D-M1-23** | 成功封套 `{code:200,message:"success",data,timestamp}`；创建 `201`，异步 `202`（M1 无异步端点）；`GET`/更新/归档 `200`。Vue 拦截器取 `body.data` 作为返回值，故服务端**必须**保持该封套 | `front-vue/src/api/http.ts`；API-CONTRACT §1 |
| **D-M1-24** | 错误封套必须含**数字 `code`** 与**字符串 `message`**，否则 Vue 的 `isErrorEnvelope` 判定失败并退化为按 HTTP 状态处理；另含 `details.errorKey`（字符串枚举），字段级错误放 `details.fieldErrors[]`（元素 `{field,errorKey,message}`） | `front-vue/src/api/errors.ts` |
| **D-M1-25** | **Vue Mock 与契约的一处已知差异**：`mock/handlers/auth.ts` 的 400 用 `details:{field:'email'}` 单对象，契约要求 `details.fieldErrors[]` 数组。**以契约为准**，J05 调整 Vue 登录错误展示，Mock 测试同步更新 | 本文件取证 |
| **D-M1-26** | `X-Request-Id` 入口回显（合法字符 `[A-Za-z0-9._:-]`，≤64），缺失/非法则生成新 UUID；该行为已在 J00 的 `RequestIdFilter` 落地 | J00 已有证据 |
| **D-M1-27** | 跨域与凭据：Vue 与 API 同源（Nginx 反代 `/api/v1`），refresh cookie `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`，无 `Domain`；写操作校验同源 `Origin` 与 `X-CSRF-Token` | API-CONTRACT §3 |

---

## 3. 错误键（errorKey）冻结表

`details.errorKey` 取值集合在 M1 冻结为下表，J02 需把它写进 OpenAPI 的枚举并在 `@RestControllerAdvice` 中集中产出。新增键必须走 §9 变更流程。

> **CHG-01（2026-12-07，J04）**：新增 `503 / SERVICE_UNAVAILABLE`，表由 20 行增至 21 行。理由与影响面见 §9.3。
>
> **CHG-02（2026-12-12，J21）**：新增 4 个 AI 上下游错误键（409 `AI_NOT_CONFIGURED`、502 `AI_AUTH_FAILED`、502 `AI_UPSTREAM_ERROR`、504 `AI_TIMEOUT`），表由 21 行增至 25 行。理由与影响面见 §9.3。

| HTTP | errorKey | 触发条件 | M1 涉及端点 |
|---|---|---|---|
| 400 | `MALFORMED_REQUEST` | JSON 语法错误、类型无法转换、缺必填查询参数 | 全部 |
| 400 | `INVALID_CREDENTIALS` | 登录邮箱或密码错误（不区分哪个错） | `POST /auth/login` |
| 401 | `UNAUTHENTICATED` | 无令牌、令牌过期、签名无效、会话已撤销 | 除 `login`/`csrf`/`refresh` 外全部 |
| 401 | `CSRF_TOKEN_INVALID` | 写操作缺 `X-CSRF-Token` 或不匹配 | 全部写操作 |
| 403 | `FORBIDDEN` | 已认证但无权限（M1 预留，单角色下不产生） | — |
| 404 | `NOT_FOUND` | 资源不存在**或**不属于当前 Owner（不区分） | 所有 `{id}` 路径 |
| 409 | `STALE_VERSION` | `version` 与当前不一致；`details.currentVersion` 带当前值 | `PUT /companies/{id}`、`PUT /contacts/{id}` |
| 409 | `COMPANY_ARCHIVED` | 对归档公司执行编辑 | `PUT /companies/{id}`、`POST /contacts` |
| 409 | `CONTACT_ARCHIVED` | 对归档联系人执行编辑 | `PUT /contacts/{id}` |
| 409 | `DUPLICATE_DOMAIN` | 新建/恢复时域名已被其他公司占用；`details.companyId` 带占用者 | `POST /companies`、`POST /companies/{id}/restore` |
| 409 | `DUPLICATE_CONTACT_EMAIL` | 同公司内邮箱重复 | `POST /contacts`、`PUT /contacts/{id}` |
| 409 | `STATE_CONFLICT` | 归档已归档、恢复未归档、恢复已合并记录 | `DELETE /companies/{id}`、`POST /companies/{id}/restore`、`DELETE /contacts/{id}`、`POST /contacts/{id}/restore` |
| 409 | `IDEMPOTENCY_CONFLICT` | 同键不同体 | `POST /contacts/batch-import` |
| 409 | `IDEMPOTENCY_IN_PROGRESS` | 同键并发处理中 | `POST /contacts/batch-import` |
| 422 | `VALIDATION_FAILED` | 字段级校验失败；`details.fieldErrors[]` 带明细 | 所有写操作 |
| 422 | `PAGE_SIZE_EXCEEDED` | `size > 100` 或 `size < 1` | 所有分页端点 |
| 422 | `UNSUPPORTED_SORT` | `sort` 字段不在白名单或方向非法 | 所有分页端点 |
| 422 | `UNSUPPORTED_FILTER` | 枚举型筛选值不在允许集合 | 公司/联系人列表 |
| 429 | `RATE_LIMITED` | 登录尝试超限；带 `Retry-After` | `POST /auth/login` |
| 409 | `AI_NOT_CONFIGURED` | AI 供应商为 NONE、缺少 baseUrl/model 或没有凭据；`details.capability` 说明缺哪项 | `/ai/**`（CHG-02） |
| 502 | `AI_AUTH_FAILED` | 供应商拒绝凭据（401/403） | `/ai/**`、`POST /settings/ai/test`（CHG-02） |
| 502 | `AI_UPSTREAM_ERROR` | 供应商 5xx、连接失败、响应非约定 JSON 或字段/证据校验失败 | `/ai/**`（CHG-02） |
| 503 | `SERVICE_UNAVAILABLE` | 部署层容量不足且**可重试**：Hikari 取连接超时、拿不到事务连接、语句超过 `default-statement-timeout`。请求未产生副作用 | 全部（CHG-01） |
| 504 | `AI_TIMEOUT` | 供应商在配置超时内无响应；`details.timeoutMs` 带实际预算 | `/ai/**`、`POST /settings/ai/test`（CHG-02） |
| 500 | `INTERNAL_ERROR` | 未预期异常（不泄露堆栈） | 全部 |

---

## 4. M1 冻结接口清单

每条接口给出：**页面入口**、请求参数、响应、状态码、错误键、需适配的 Vue 字段。所有路径前缀 `/api/v1`。

### 4.1 认证（API-03 / J05）

Vue 现状：`src/api/modules/auth.ts:27` 只有 `login`、`:29` 只有 `logout`，**无 `csrf`/`me`/`refresh`**；`src/stores/auth.ts` 只把 `{user, signedInAt}` 存 `sessionStorage`，不存令牌；`src/router/guards.ts` 的登录态来自本地存储而非服务端。这三点是 M1 必须的适配。

| # | 方法 路径 | 页面入口 | 请求 | 响应 `data` | 成功 | 错误键 |
|---|---|---|---|---|---|---|
| A1 | `GET /auth/csrf` | `/login` 打开时 | — | `{csrfToken}` + 绑定 cookie | 200 | — |
| A2 | `POST /auth/login` | `/login` 提交 | `{email,password}` | `{user:{email,displayName,role},accessToken,expiresIn}` + refresh cookie | 200 | `INVALID_CREDENTIALS`、`RATE_LIMITED`、`VALIDATION_FAILED` |
| A3 | `GET /auth/me` | 刷新恢复、路由守卫 | — | `{email,displayName,role}` | 200 | `UNAUTHENTICATED` |
| A4 | `POST /auth/refresh` | 令牌过期自动刷新 | — （cookie + `X-CSRF-Token`） | `{accessToken,expiresIn}` | 200 | `UNAUTHENTICATED`、`CSRF_TOKEN_INVALID` |
| A5 | `POST /auth/logout` | 退出 | — | `null` | 200 | — |

**需适配的 Vue 字段/行为**

1. `AuthUser` 增加 `accessToken`、`expiresIn` 的承载（存内存，不落 `sessionStorage`）。
2. `stores/auth.ts` 的 `isSession` 校验改为「先调 `/auth/me` 确认会话」，本地缓存只做首屏避免闪烁。
3. `guards.ts` 在无内存令牌时先尝试 `refresh`，失败才跳 `/login?redirect=`；`safeRedirect` 逻辑保留。
4. 多标签并发刷新以 `409 / REFRESH_RACE` 表达（API-CONTRACT §4），Vue 用 Web Locks 单飞。
5. 登录错误展示从 `details.field` 改为 `details.fieldErrors[]`（D-M1-25）。

### 4.2 公司（API-05 / J06）

Vue 现状：`src/api/modules/companies.ts:55-74`。

| # | 方法 路径 | 页面入口 | 请求参数 | 响应 `data` | 成功 | 错误键 |
|---|---|---|---|---|---|---|
| C1 | `GET /companies` | `/crm/companies` | `page`、`size`、`sort`、`keyword`、`country`、`industry`、`companyType`、`grade`、`status`、`source`、`archived` | `{records: CompanyRow[], total, page, size, stats}` | 200 | `PAGE_SIZE_EXCEEDED`、`UNSUPPORTED_SORT`、`UNSUPPORTED_FILTER` |
| C2 | `POST /companies` | `/crm/companies` 新建 | `CompanyCreatePayload`（必填 `companyName`、`website`、`countryCode`、`sourceNote`） | `CompanyDetail` | **201** | `VALIDATION_FAILED`、`DUPLICATE_DOMAIN` |
| C3 | `GET /companies/{id}` | `/crm/companies/:id` | — | `CompanyDetail`（含 `stage`） | 200 | `NOT_FOUND` |
| C4 | `PUT /companies/{id}` | 详情页编辑、Pipeline 状态变更 | `{fields?, leadStatus?, reason?, version}` | `{...CompanyDetail, changes[], stopped, stopState}` | 200 | `NOT_FOUND`、`STALE_VERSION`、`COMPANY_ARCHIVED`、`VALIDATION_FAILED` |
| C5 | `DELETE /companies/{id}` | 列表/详情归档 | body `{reason?}` | `{id, stoppedTasks}` | 200 | `NOT_FOUND`、`STATE_CONFLICT` |
| C6 | `POST /companies/{id}/restore` | 归档页恢复 | — | `CompanyDetail` | 200 | `NOT_FOUND`、`STATE_CONFLICT`、`DUPLICATE_DOMAIN` |
| C7 | `GET /companies/{id}/contacts` | 详情「联系人」页签 | `page`、`size`、`archived` | `ContactPage` | 200 | `NOT_FOUND`、`PAGE_SIZE_EXCEEDED` |
| C8 | `GET /companies/{id}/sources` | 详情「数据来源」页签 | — | `CompanySources`（`records`、`seedOnly`、`primary`） | 200 | `NOT_FOUND` |
| C9 | `GET /companies/{id}/timeline` | 详情「活动时间线」页签 | `category?`（`DISCOVERY`/`CRM`/`TRADE`/`EMAIL`/`FOLLOWUP`/`AI`/`SALES`） | `CompanyTimeline`（`records`、`categories[]`、`stage`） | 200 | `NOT_FOUND`、`UNSUPPORTED_FILTER` |

**M1 不交付但 Vue 已调用的公司子资源**（页面保留、按能力状态呈现，返回 `404`/空集合前须先在前端显式禁用）：

- `GET /companies/{id}/trade-records` → M2，API-09（J09 后）
- `GET /companies/{id}/emails` → M3，API-11
- `GET /followups?companyId=&view=all` → M3，API-13
- `GET /ai/companies/{id}/history` → M4，API-15

**公司列表 `stats` 口径冻结**（`{total,A,B,C,D,unknown,archived}`）：

- `total`、`A`～`D`、`unknown` 基于**当前筛选条件下的未归档公司全集**计算，与分页无关；
- `archived` 为归档公司总数（不受当前筛选影响），供归档 tab 显示；
- `CompanyRow.contacts` 由联系人表按公司聚合得出（排除归档联系人），不存冗余列；
- 公司列表查询预算：主查询 1 + `COUNT` 1 + 联系人聚合 1 + `stats` 1 = **最多 4 条业务 SELECT**，与行数无关（[开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md) N+1 条款；Q-31）。

**公司详情 `stage`**：由 `leadStatus` 经固定映射得到 `{stages, reached, offPath, mapping}`；映射表随 OpenAPI 一并冻结（TBD-18 的 13 值枚举见 D-M1-28）。

### 4.3 联系人（API-06 / J07）

Vue 现状：`src/api/modules/contacts.ts:35-43`。

| # | 方法 路径 | 页面入口 | 请求参数 | 响应 `data` | 成功 | 错误键 |
|---|---|---|---|---|---|---|
| K1 | `GET /contacts` | `/crm/contacts` | `page`、`size`、`sort`、`keyword`、`companyId`、`jobTitle`、`status`、`source`、`contactability`、`archived` | `{records, total, page, size, stats}` | 200 | `PAGE_SIZE_EXCEEDED`、`UNSUPPORTED_SORT`、`UNSUPPORTED_FILTER` |
| K2 | `POST /contacts` | 列表新建、公司详情页签新建 | `ContactPayload`（必填 `companyId`、`source`，姓名二选一或全名） | `ContactWriteResult` | **201** | `VALIDATION_FAILED`、`COMPANY_ARCHIVED`、`DUPLICATE_CONTACT_EMAIL` |
| K3 | `GET /contacts/{id}` | 编辑弹窗 | — | `ContactRow` + `history` | 200 | `NOT_FOUND` |
| K4 | `PUT /contacts/{id}` | 编辑弹窗 | `ContactPayload` + `version` | `ContactWriteResult`（含 `changes[]`） | 200 | `NOT_FOUND`、`STALE_VERSION`、`CONTACT_ARCHIVED`、`DUPLICATE_CONTACT_EMAIL`、`VALIDATION_FAILED` |
| K5 | `DELETE /contacts/{id}` | 列表/页签归档 | — | `{id}` | 200 | `NOT_FOUND`、`STATE_CONFLICT` |
| K6 | `POST /contacts/{id}/restore` | 归档列表恢复 | — | `ContactRow` | 200 | `NOT_FOUND`、`STATE_CONFLICT` |
| K7 | `POST /contacts/import-preview` | 导入向导预览 | `ContactImportPayload`（`fileName`、`rows[]`、`source`、`license`、`idempotencyKey`） | `{rows, create, invalid[], warnings[], sample[]}` | 200 | `VALIDATION_FAILED` |
| K8 | `POST /contacts/batch-import` | 导入向导提交 | 同上 | `{id, created, failed, status, replayed?}` | **201** | `VALIDATION_FAILED`、`IDEMPOTENCY_CONFLICT`、`IDEMPOTENCY_IN_PROGRESS` |

**联系人校验规则冻结**（与 Vue 交互一致，供 J07 实现与测试）：

| 规则 | 失败响应 |
|---|---|
| 所属公司必须存在且未归档 | `409 / COMPANY_ARCHIVED`（不存在则 `404 / NOT_FOUND`） |
| 姓名为空（`fullName` 为空且 `firstName`+`lastName` 均为空） | `422 / VALIDATION_FAILED`，`fieldErrors:[{field:"fullName"}]` |
| 邮箱格式非法 | `422 / VALIDATION_FAILED`，`fieldErrors:[{field:"email"}]` |
| 同公司内邮箱重复 | `409 / DUPLICATE_CONTACT_EMAIL` |
| `linkedinUrl` 非 `https://(www.)linkedin.com/(in|company)/...` | `422 / VALIDATION_FAILED` |
| `source` 不在 `WEBSITE`/`CSV_IMPORT`/`MANUAL`/`EXHIBITION` | `422 / VALIDATION_FAILED` |
| `country` 缺省时继承公司 `countryCode` | —（服务端补默认值） |
| `emailStatus` 只能手工设为 `VALID`/`UNVERIFIED`/`INVALID`；`BOUNCED`/`UNSUBSCRIBED` 来自真实邮件事件 | `409 / STATE_CONFLICT` |
| 联系人 `contactability` 由后端计算（抑制名单、退信、退订），UI 只显示 | — |

**联系人列表 `stats` 口径**（`{total, contactable, unverified, blocked, noEmail, archived}`）：`total` 为未归档联系人，按 `contactability.state` 分桶，`archived` 单列。

**CSV 导入冻结语义**

- 表头（snake_case）：`company_domain`、`full_name`、`first_name`、`last_name`、`email`、`job_title`、`department`、`phone`。
- 数据行行号从 **2** 起（表头占第 1 行），错误定位用该行号。
- 公式注入检测：以 `=`、`@` 开头，或以 `+`/`-` 后接非数字开头 → 该列判为非法（`Formula-like value`）。
- **只按官网域名精确匹配公司，绝不按名称匹配、绝不自动创建公司**（`front-vue/src/types/crm.ts` 注释与 `mock/handlers/crm.ts:661-675` 一致）。
- 无匹配公司 → `No active company with domain “x”`。
- `source` 与 `license` 必填，缺一返回 `422 / VALIDATION_FAILED`。
- 行级结果分三类：`create`（可建）、`invalid`（必错）、`warnings`（可疑但可建）。
- 批次状态：全部成功 `COMPLETED`；部分成功 `PARTIAL_SUCCESS`；全部失败 `FAILED`。
- 幂等：同 `Idempotency-Key` 同体 → 返回原批次 + `replayed:true`。

### 4.4 Dashboard 与活动流（API-14 部分 / J08）

Vue 现状：`src/api/modules/dashboard.ts:50-63`，`DashboardView.vue:40-48` 并发 9 个请求。

| # | 方法 路径 | M1 是否交付 | 响应 `data` | 说明 |
|---|---|---|---|---|
| D1 | `GET /dashboard/overview` | **交付（部分字段）** | `DashboardOverview` | 见下方字段口径 |
| D2 | `GET /dashboard/leads-trend` | **交付** | `{days, points[{date,count}], total}` | 按日聚合新建公司数 |
| D3 | `GET /dashboard/country-stats` | **交付** | `{items[{countryCode,countryName,count}], total}` | 按 `country_code` 分组 |
| D4 | `GET /dashboard/grade-stats` | **交付** | `{items[{grade,count}], total}` | 无评级归 `UNKNOWN` |
| D5 | `GET /dashboard/source-stats` | **交付** | `{items[{source,label,count}], total, attribution}` | 按公司 `source` 分组 |
| D6 | `GET /dashboard/conversion` | **交付** | `{stages[{label,count}], excluded, mapping, cohort}` | 由 `leadStatus` 映射阶段 |
| D7 | `GET /dashboard/followup-stats` | 交付空壳 | `{today:[],overdue:[],next7:[],counts:{today:0,overdue:0,next7:0}}` | M3 才有真实跟进 |
| D8 | `GET /dashboard/pending-replies` | 交付 | `{count:0}` | M3 才有真实邮件 |
| D9 | `GET /activities` | 交付 | `DashboardActivity[]` | 由已交付记录派生 |
| D10 | `GET /notifications` | 交付 | `NotificationItem[]` | `PENDING_REPLIES` 恒 `count:0` |

**`DashboardOverview` 字段口径冻结**

| 字段 | M1 取值 | 说明 |
|---|---|---|
| `days` / `from` | 回显请求区间 | `days` ∈ `{7,30,90}`，非法值 `422` |
| `totalCompanies` / `totalCompaniesDelta` | 真实计数 + 环比 | 未归档公司 |
| `totalContacts` / `totalContactsDelta` | 真实计数 + 环比 | 未归档联系人（**取联系人表计数**，不再用各公司 `contacts` 字段求和） |
| `newLeads` / `newLeadsDelta` | 真实计数 + 环比 | 区间内新建公司 |
| `qualifiedLeads` | 真实计数 | `leadStatus` 阶段 ≥ `QUALIFIED` |
| `activeOpportunities` | **`0`** | 商机在 M4；不得编造 |
| `emailsSent` / `emailsSentDelta` / `emailsAccepted` / `emailsFailed` / `emailsReplied` / `emailsRepliedDelta` | **`0`** | 邮件在 M3 |
| `emailsDelivered` | **恒 `null`** | 供应商不提供送达事件 |
| `deliveryEventsReliable` | **恒 `false`** | 同上 |
| `pendingReplies` | **`0`** | 邮件在 M3 |
| `definitions` | 每个已交付指标的 SQL 口径文字说明 | 供前端 tooltip 显示「这个数怎么来的」 |

**区间与环比算法冻结**（沿用 Mock 已实现口径，保证切真实 API 后页面数值不跳变）：

- 以 Owner 时区（IANA）当日零点为锚，`from = today0 - (days-1)*1d`，`prevFrom = from - days*1d`；
- 区间判定左闭右开：`t >= a && (b == null || t < b)`；
- 环比 `pct(cur, base) = base ? round((cur-base)/base*1000)/10 : null`，**基数为 0 时为 `null`，禁止编造百分比**；
- 未知/无数据一律 `null` 或 `0`，不得用样例数字。

---

## 5. 枚举冻结（M1 使用部分）

| 枚举 | 取值 | 来源 |
|---|---|---|
| `LeadGrade` | `A`、`B`、`C`、`D`、`UNKNOWN` | `front-vue/src/types/index.ts:31` |
| `LeadStatus` | `NEW`、`VERIFIED`、`QUALIFIED`、`CONTACTED`、`REPLIED`、`INTERESTED`、`QUOTATION`、`SAMPLE`、`NEGOTIATION`、`WON`、`LOST`、`NURTURE`、`DO_NOT_CONTACT`（13 值） | `index.ts:38-53`；TBD-18 已否决旧 7 值规范 |
| `SourceType` | `GOOGLE`、`CUSTOMS`、`LINKEDIN`、`WEBSITE`、`B2B`、`EXHIBITION`、`CSV_IMPORT`、`MANUAL` | `index.ts:57-70` |
| `ContactSource` | `WEBSITE`、`CSV_IMPORT`、`MANUAL`、`EXHIBITION` | `types/crm.ts:24` |
| `ContactabilityState` | `OK`、`UNVERIFIED`、`BLOCKED`、`NO_EMAIL`、`ARCHIVED` | `types/crm.ts` |
| `EmailVerificationStatus` | `VALID`、`UNVERIFIED`、`INVALID`、`BOUNCED`、`UNSUBSCRIBED` | `index.ts:93` |
| `Currency` | `USD`、`EUR`、`GBP`、`CNY`、`JPY` | `index.ts:153` |
| `TimelineCategory` | `DISCOVERY`、`CRM`、`TRADE`、`EMAIL`、`FOLLOWUP`、`AI`、`SALES` | `index.ts:210` |
| `role` | `OWNER`（M1 唯一值） | `stores/auth.ts` |

---

## 6. 页面 / 接口 / 用例对应表

用于回答「M1 每个接口是否可追溯到页面或验证用途」。Q 编号见 [测试计划](TEST-PLAN.md)，F 编号见 [Vue 联合自检](VUE-SELF-CHECK.md)。

| 接口 | 页面 | 验证用途（Q/F） | 子任务 |
|---|---|---|---|
| `GET /auth/csrf` | `/login` | Q-04（错误体）、Q-07（CSRF） | API-03.02 |
| `POST /auth/login` | `/login` | Q-05、Q-07、Q-08；F1/F3 前置 | API-03.01/02 |
| `GET /auth/me` | 全局（刷新恢复） | Q-05、Q-06 | API-03.03 |
| `POST /auth/refresh` | 全局（过期续期） | Q-05、Q-06、Q-07 | API-03.02/03 |
| `POST /auth/logout` | 顶栏退出 | Q-05（撤销即时生效） | API-03.03 |
| `GET /companies` | `/crm/companies` | Q-04、Q-10、Q-11、Q-31、Q-33；F1 下钻 | API-05.01 |
| `POST /companies` | `/crm/companies` | Q-10、Q-32；F3 | API-05.02 |
| `GET /companies/{id}` | `/crm/companies/:id` | Q-10、Q-32、Q-33 | API-05.02 |
| `PUT /companies/{id}` | 详情编辑、状态变更 | Q-09（409）、Q-33 | API-05.03 |
| `DELETE /companies/{id}` | 归档 | Q-09、Q-33 | API-05.03 |
| `POST /companies/{id}/restore` | 归档页 | Q-09 | API-05.03 |
| `GET /companies/{id}/contacts` | 详情联系人页签 | Q-10、Q-31、Q-33 | API-06.01 |
| `GET /companies/{id}/sources` | 详情来源页签 | Q-10（来源可追溯） | API-05.04 |
| `GET /companies/{id}/timeline` | 详情时间线页签 | Q-10 | API-05.04 |
| `GET /contacts` | `/crm/contacts` | Q-04、Q-08、Q-11、Q-31、Q-33 | API-06.01 |
| `POST /contacts` | 联系人新建 | Q-10、Q-32；F3 | API-06.02 |
| `GET /contacts/{id}` | 编辑弹窗 | Q-10、Q-32 | API-06.02 |
| `PUT /contacts/{id}` | 编辑弹窗 | Q-09、Q-33 | API-06.02 |
| `DELETE /contacts/{id}` | 归档 | Q-09 | API-06.02 |
| `POST /contacts/{id}/restore` | 归档列表 | Q-09 | API-06.02 |
| `POST /contacts/import-preview` | 导入向导 | Q-15（分行结果与冲突报告） | API-06.03 |
| `POST /contacts/batch-import` | 导入向导 | Q-15、Q-09（幂等） | API-06.03 |
| `GET /dashboard/overview` | `/dashboard` | Q-10、Q-23（口径）、Q-33；F1 | API-14.01 |
| `GET /dashboard/leads-trend` | `/dashboard` | Q-33；F1 | API-14.01 |
| `GET /dashboard/country-stats` | `/dashboard` | Q-23、Q-33；F1 下钻 | API-14.01 |
| `GET /dashboard/grade-stats` | `/dashboard` | Q-23、Q-33 | API-14.01 |
| `GET /dashboard/source-stats` | `/dashboard` | Q-23、Q-33 | API-14.01 |
| `GET /dashboard/conversion` | `/dashboard` | Q-23、Q-33 | API-14.01 |
| `GET /dashboard/followup-stats` | `/dashboard` | Q-33（空壳不造假） | API-14.01 |
| `GET /dashboard/pending-replies` | `/dashboard` | Q-33（空壳不造假） | API-14.01 |
| `GET /activities` | `/dashboard`、详情时间线 | Q-33 | API-14.02 |
| `GET /notifications` | 顶栏铃铛 | Q-33 | API-14.02 |

**验证用途非页面的接口**：`GET /auth/csrf` 与 `POST /auth/refresh` 没有独立页面，其存在理由是 Q-05/Q-07 的安全验证；`GET /dashboard/pending-replies` 与 `GET /dashboard/followup-stats` 在 M1 交付**空壳**，理由是让页面结构在 M1 就固定下来，M3 只换数据源不换契约。

---

## 7. 与现有 Vue 的差异结论

这是 J01 完成标准的第二条。逐项给出**结论**，不留「待议」。

| # | 差异点 | 现状（Vue） | 冻结结论 | 处理编号 |
|---|---|---|---|---|
| V1 | 登录态来源 | `guards.ts` 只读 `sessionStorage`，不调服务端 | 改为「内存令牌 + `GET /auth/me` 恢复」，`sessionStorage` 只缓存 `user` 用于首屏 | J05 |
| V2 | 缺 `csrf`/`me`/`refresh` 三个方法 | `auth.ts` 仅 `login`/`logout` | 补齐三方法，`http.ts` 注入 Bearer 并实现单次共享刷新 | J05 |
| V3 | 登录错误体形状 | Mock 用 `details:{field}` 单对象 | 以契约为准改 `details.fieldErrors[]`；Mock 与单测同步改 | J05 |
| V4 | 公司 `id` 类型 | `number`（`types/crm.ts:117` 等，约 20 处 API 签名 + 多处组件） | 改为 `string`；路由参数按字符串传递，不再 `Number(route.params.id)` | J06 |
| V5 | 联系人 `id` 形态 | `"CT-n"` 字符串 | 改为服务端不透明 ID（不再有 `CT-` 前缀语义）；Vue 无 `CT-` 硬编码依赖，改动集中在类型与 Mock 夹具 | J07 |
| V6 | 联系人时间字段 | `createdAt/updatedAt: number`（epoch 毫秒） | 改为 ISO 8601 字符串，与公司字段一致 | J07 |
| V7 | 列表默认页大小 | 页面显式 `size:10`；服务端默认 20、上限 100 | 保留前端 10，不改服务端默认 | J06/J07 |
| V8 | 导出全量拉取 | `CompaniesView.vue:340`、`ContactsView.vue:356` 用 `size:100000` | 改分页遍历（或后续走 API-17 导出接口），M1 内必须消除 | J06/J07 |
| V9 | 公司子资源越界调用 | 详情页调用 `trade-records`/`emails`/`followups`/`ai history` | M1 后端不实现；前端按「能力未接入」禁用并说明 | J06/J08 |
| V10 | 公司计数来源 | Mock 的 `totalContacts` 取各公司 `contacts` 字段求和 | 真实实现取联系人表计数；`CompanyRow.contacts` 仍为派生聚合值 | J06 |
| V11 | 公司详情路由参数 | `Number(route.params.id)`（`CompanyDetailView.vue:123`） | 去掉 `Number()`，直接用字符串 | J06 |
| V12 | 空值与未知值 | 前端已约定未知为 `null` | 服务端同口径，Q-32 逐字段验证 | J06/J07 |
| V13 | Vite 代理 | `vite.config.ts` 无 `/api/v1` 代理 | 增加代理到后端；两个 Playwright 入口独立 | J02/J08 |
| V14 | `ContactSelector`/`EmailComposer` 等组件签名 | `companyId: number` | 随 V4 一并改 `string`；M1 只改被 M1 页面用到的部分 | J07 |

---

## 8. M2～M4 边界

M1 冻结时同步登记后续阶段边界，避免实现期扩张。边界只写「谁在哪个编号交付」，不写设计细节。

| 阶段 | 范围 | 编号 | 与 M1 的接口关系 |
|---|---|---|---|
| **M2** 采集到入库 | 搜索受理/历史、采集任务、Raw/Normalized、去重、导入批次、交易记录、海关 | J09、J11、J12、J20 | 公司/联系人接口**签名不变**，仅新增 `source`/`sources`/`timeline` 的数据来源；`trade-records` 由 API-09 新增 |
| **M3** 邮件与部署 | 邮箱账户、模板、Campaign、审批、发送、IMAP、抑制、跟进、核心 Dashboard 真实指标 | J10、J13、J14、J15、J16、J17、J18、J19 | `followup-stats`/`pending-replies`/`emails*` 由空壳换真实 SQL，**契约形状不变** |
| **M4** 扩展 | AI、商机/RFQ/报价、扩展 Analytics、海关深水区 | J21、J22、J23 | `activeOpportunities` 从 `0` 变为真实计数；AI 历史接口新增 |

---

## 9. 变更流程与供方待决项

### 9.1 变更流程

1. 需要改动本文件任一条冻结结论时，先在 [进度记录](PROGRESS.md) 的「决策与变化」追加一行，写明**改哪条 D-M1-xx、为什么、影响哪些端点与页面**。
2. 同步更新本文件对应小节，并在小节内标注变更编号。
3. 涉及已交付 OpenAPI 的改动，须由 J02 的兼容 diff 检查确认是否破坏性；破坏性改动需要重新跑受影响的 Q 用例。

### 9.2 供方与产品待决项（M1 不阻塞，但 M1 之后立即需要）

| 编号 | 待决内容 | 阻塞的编号 | 当前处理 |
|---|---|---|---|
| TBD-02 | 认证方式、会话策略、Owner 初始化的最终形态 | J05 | 按 D-M1-01～04 先实现，Owner 由运维命令创建 |
| TBD-04 | Raw → Normalized → CRM 三层缺标准化表 | J09、J12 | M1 不涉及 |
| TBD-05 | 字段可空与软删除的最终清单 | J03、J06 | 按 D-M1-19、D-M1-09 先实现 |
| TBD-06 | 企业缺 `state`/`annual_revenue`，联系人缺 `first_name`/`last_name`/`country` | J03、J06、J07 | 按 Vue 已有字段补齐列，OpenAPI 先声明为可选 |
| TBD-08 | 域名/公司名标准化与合并规则 | J12 | 恢复已合并记录在 M1 返回 `409 / STATE_CONFLICT` |
| TBD-17 | Dashboard 指标口径 | J08、J17 | M1 按 §4.4 冻结口径实现，`definitions` 字段承载文字说明 |
| TBD-18 | 状态/商机映射 | J06、J08 | 按 13 值 `LeadStatus` 实现，映射表随 OpenAPI 冻结 |
| TBD-21 | API 参数/错误码/并发约定的最终确认 | J02 | 本文件即当前基线 |
| TBD-24 | Excel 导入导出 | J07、J17 | M1 只做 CSV（JSON rows 提交），XLSX 延后 |
| TBD-26 | 跟进 Day 0/3/7/14/30 相对或绝对 | J16 | M1 不涉及 |
| TBD-27 | 精确版本与 Redis 用途 | J03、J05 | 版本已由 J00 锁定；Redis 用于限流与会话摘要 |
| TBD-28 | ER 方向、唯一性、金额精度 | J03、J06 | 金额按 D-M1-08；唯一性按 D-M1-22 |

---

### 9.3 变更记录

| 编号 | 日期 | 改动 | 理由 | 影响面 |
|---|---|---|---|---|
| CHG-01 | 2026-12-07 | 错误键集合 20 → 21，新增 `503 / SERVICE_UNAVAILABLE`（位于 `RATE_LIMITED` 与 `INTERNAL_ERROR` 之间，保持按状态码升序） | `BACKEND-DEPLOYMENT.md`「连接预算」与 Q-03 要求：连接池饱和/语句超时属于**可重试**的部署层容量问题，返回 500 会让客户端放弃重试、网关误摘健康副本。J04 交付 Compose 与连接预算时必须给出该分支 | 端点：全部（由 `ApiExceptionHandler` 集中产出，非业务代码手写）；页面：Vue `errorText.ts` 未命中键时回落 `message`，不阻塞，但应补 `common.errors.key.SERVICE_UNAVAILABLE` 中英文案；契约：`pcb-v1.yaml` 枚举 + `validate_contract.py` 期望集合 + 本表。**非破坏性**：只增键不改既有键语义，`additionalProperties: true` 的客户端不受影响 |
| CHG-02 | 2026-12-12 | 错误键集合 21 → 25，新增 `409 / AI_NOT_CONFIGURED`、`502 / AI_AUTH_FAILED`、`502 / AI_UPSTREAM_ERROR`、`504 / AI_TIMEOUT` | `API-CONTRACT.md` §1 已约定 502/503/504 分别表达上游失败、暂时不可用和超时；Q-24 要求 AI 未配置/超时/额度/非法结果**可追踪**，Q-27 要求记录配置态、实际连接态和验证态。把四类失败压成同一个 409 会让前端无法决定「去设置、换密钥、重试还是人工复核」 | 端点：`/ai/**` 全部写操作与 `POST /settings/ai/test`；页面：`AiConfigView` 状态标签新增 `AUTH_FAILED/TIMEOUT/UNREACHABLE`，四个 AI 工具沿用 `ErrorState` 展示受控文案；契约：`pcb-v1.yaml` 枚举 + 本表 + `ErrorKey.java`。额度超限复用 `429 / RATE_LIMITED`（`details.scope=AI_DAILY_RUNS`），不新增键。**非破坏性**：只增键 |

---

## 10. 本文件的验收方式

- 本文件由 J01 交付，**不产生代码**；可执行验证在 J02 起进行（`.\mvnw.cmd -B verify`、OpenAPI diff、MockMvc 契约样例）。
- Q-01 的「范围/字段审查」子项：本文件 §4 与 §7 即审查记录，逐条可回溯到 Vue 源码位置。
- J02 的完成标准要求「200/201/202 解包、400/422、409、错误键、请求 ID、空集合有合约或 MockMvc 证据」——本文件 §3、§4 提供合约侧输入，J02 负责把其变成 `contracts/openapi/pcb-v1.yaml` 与测试样例。
