# PCB Lead Intelligence API 对接规范

版本 0.1，设计提案，适用路径 `/api/v1`。逐接口调用位置见 [接口盘点](ENDPOINT-INVENTORY.md)。

## 1. 公共协议

| 项目 | 规则 |
|---|---|
| 部署和编码 | Vue 与 API 同源，HTTPS，JSON UTF-8。Vite 开发模式通过代理转发原始 `/api/v1` 前缀。 |
| 成功 | GET/更新/归档用 HTTP 200，创建已持久化资源用 201，异步受理用 202，202 带可轮询的 `Location`。JSON 统一 `{code:200,message:"success",data,timestamp}`，无数据返回 `data:null`。Vue 现有拦截器以 JSON 的 `code=200` 判定成功。 |
| 失败 | 失败使用真实 HTTP 4xx/5xx。错误体含数字 `code`、`message`、`timestamp`、`details.errorKey` 和可选 `details.fieldErrors[]`。`fieldErrors` 元素为 `{field,errorKey,message}`，前端通过稳定的 key 绑定本地化提示。Security 与业务异常沿用同结构。 |
| 关联 | 入口检查并回显 `X-Request-Id`，缺失或非法时生成；日志、响应、异步事件使用可追溯关联 ID，服务端记录最终生效值。 |
| 分页 | `page` 从 1 开始，默认 `size=20`，提案上限 100。返回 `{records,total,page,size}`，支持现有页面的显式 `stats` 扩展。空集合 `[]`、总数 0。排序用现有 `sort=field,asc\|desc`，字段白名单和主键并列排序固定。未知字段或超限明确报 422。 |
| 查询 | 公司筛选保留 `country=DE`，对象字段为 `countryCode`。Dashboard 下钻或旧书签存国家名时由 Vue 映射成 ISO 3166-1 alpha-2。数组参数统一重复键，经 Axios 序列化器和 OpenAPI 示例对照验证。各列表冻结自己的筛选字段、枚举、默认排序、统计口径和可空字段。 |
| 并发写 | 编辑类资源在接口明确 `version`。业务更新使用 `id + owner_id + version` 条件更新；版本过期为 `409 / STALE_VERSION`，由 Vue 刷新后提示用户。归档保留历史。状态动作由服务端验证迁移及来源。 |
| 幂等写 | 搜索、导入、发信、任务重试等有重复副作用的动作要求 `Idempotency-Key`。作用域 `ownerId + operationId + key`，请求指纹覆盖方法、目标 ID 和规范化业务内容。同键同内容返回原受理结果与 ID，同键异内容返回 409。前端以逻辑动作生成一次，同一动作超时重试复用；用户发起新动作生成新键。 |
| 幂等记录 | 使用 PostgreSQL 唯一约束，与业务记录及 Outbox 一起提交，并发同键等待首个事务或返回可重试的 `IDEMPOTENCY_IN_PROGRESS`。提案 API 重试窗口至少 72 小时，发信审批、外部结果、消费副作用继续由持久业务键和保留期约束。联调阶段接受旧 body 键，若 header 与 body 同时存在则必须相同。 |
| 文件 | 先兼容 Vue 把 CSV 解析为 JSON rows 提交预检及导入，服务端限制字节数与行数并重验。超出容量的文件走经授权的上传和异步导入。下载使用独立响应类型及 `Content-Disposition`，按当前 Owner 鉴权和转义 CSV 公式；Vue 下载模块显式处理 Blob 及 JSON 错误。XLSX 随 TBD-24 确认。 |

| HTTP | 建议语义与前端行为 |
|---|---|
| 400 / 422 | 400 为 JSON 或参数语法错误；422 为字段、筛选和业务输入校验，显示表单错误 |
| 401 / 403 / 404 | 401 为凭据缺失或失效；403 为已认证但动作不允许或 CSRF 校验失败；资源不存在或跨 Owner 访问统一 404 |
| 409 | 版本/状态冲突、同键异请求、正在处理等，以 `details.errorKey` 分支 |
| 413 / 429 | 请求容量超限或限流，429 返回 `Retry-After` |
| 502 / 503 / 504 | 上游失败、暂时不可用或超时；服务端和代理响应形状分别纳入测试 |

以下为版本冲突示例。

```json
{
  "code": 409,
  "message": "The company was updated by another request.",
  "data": null,
  "timestamp": "2026-12-06T18:00:00Z",
  "details": {
    "errorKey": "STALE_VERSION",
    "currentVersion": 8
  }
}
```

### 类型收口

- 传输层新增契约的资源 ID 定为不透明字符串，PostgreSQL 可以使用 bigint 或 UUID。现有 Vue 的公司、邮件、跟进等数字 ID 与联系人、任务等字符串 ID 混用。对应模块在切真实 API 前同步调整 DTO、路由 params、表格选择、筛选、外键和测试数据，避免通过 `Number(id)` 截断。ID 全链路支持超过 JavaScript 安全整数范围的值。
- 时刻统一 ISO 8601 带偏移，服务端以 UTC 输出，保存为 `timestamptz`。日期用 `YYYY-MM-DD`；Dashboard 和跟进日期边界以 Owner 设置的 IANA 时区计算，区间采用起点包含、终点排除。若现有视图需要毫秒，在 API 适配层转换，逐步迁移。金额以十进制字符串和币种传输，未知数据按 schema 返回 `null`。
- 遗留字段、状态文本和枚举值在过渡期集中于各 `src/api/modules/*` 适配。数组列表、图表聚合和分页数据显示各自契约。Provider 兼容、能力状态、CRM 线索状态和商机阶段独立冻结；耗时或动作状态使用稳定机器码。请求中的缺字段、显式 `null`、空字符串和空集合按字段及动作分别约定，更新必须可区分保留与清空。详见 [Java 开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md)。

## 2. Spring Security 与 JWT

采用短时 access JWT + 可轮换 refresh cookie。Access JWT 建议 10 分钟，包含 `iss`、`aud`、`sub`、`sid`、`iat`、`exp`、`jti` 和角色，采用服务端私钥签名，以 `kid` 支持轮换。Vue 仅在内存持有 access JWT，浏览器存储可缓存非权威的显示资料。正式路由守卫等待会话恢复。Security 验证签名、受众、时效和当前 `sid` 的生效状态，服务层从认证主体提取 Owner ID 并检查数据归属。

| Endpoint | 请求与响应 |
|---|---|
| `GET /auth/csrf` | 匿名或已登录时初始化 CSRF token，返回 `data: {csrfToken}`，同时设置与校验绑定的 cookie。 |
| `POST /auth/login` | 请求 `{email,password}`，成功 `data:{user:{email,displayName,role},accessToken,expiresIn}`，设置 refresh cookie，轮换 CSRF token。错误凭据统一 401。 |
| `GET /auth/me` | Bearer 校验后返回当前 `AuthUser`。 |
| `POST /auth/refresh` | 校验 refresh cookie 和 CSRF，原子轮换后返回和登录相同的 token 数据，并下发新 cookie。 |
| `POST /auth/logout` | 通过有效会话或 refresh cookie 定位并撤销当前 `sid`，清除 cookie，返回 `data:null`。重复退出可安全重放。 |

Refresh 使用高熵随机值，建议空闲 7 天、绝对有效期 30 天，原值仅在 `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth` 且省略 Domain 的 cookie 中，服务端保存摘要和会话链。Cookie 支撑的写操作，包括登录、刷新和退出，校验同源 Origin 与 `X-CSRF-Token`；CSRF token 在登录和退出时轮换，认证响应带 `Cache-Control: no-store`。凭据通过 Spring PasswordEncoder 强哈希，初始化 Owner 和恢复流程与部署密钥分开落实。

**首批联调样例。** 从同源 `GET /api/v1/auth/csrf` 取得 token 后，浏览器携带 cookie 和 `X-CSRF-Token` 提交 `POST /api/v1/auth/login`。以下为 HTTP 200 的示例体，`expiresIn` 单位为秒。

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "user": {
      "email": "owner@example.invalid",
      "displayName": "Owner",
      "role": "OWNER"
    },
    "accessToken": "<access-jwt>",
    "expiresIn": 600
  },
  "timestamp": "2026-12-06T18:00:00Z"
}
```

登录成功后用 `Authorization: Bearer <access-jwt>` 请求 `GET /api/v1/companies?country=DE&page=1&size=20&sort=companyName,asc`。以下为该筛选无匹配且库为空时的示例体。

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "records": [],
    "total": 0,
    "page": 1,
    "size": 20,
    "stats": { "total": 0, "A": 0, "B": 0, "C": 0, "D": 0, "unknown": 0, "archived": 0 }
  },
  "timestamp": "2026-12-06T18:00:00Z"
}
```

### Vue 联调改造

1. 为 `auth.ts` 加入 csrf、me、refresh，登录响应拆为资料和内存 token。启动时先获取 CSRF token 再通过 refresh 恢复会话，登录/退出轮换后重新读取。会话恢复异常按 401 和临时故障分别处理，保留安全的站内回跳。
2. 在 `http.ts` 注入 Bearer，业务请求遇到访问令牌过期时执行单次共享刷新并重放一次，重放携带原幂等键和请求体，普通写操作须在安全可判定时才重放。登录、刷新和退出请求跳过该拦截循环，403 保持登录。
3. 一个标签页内合并并发刷新，多标签可用同源 Web Locks 串行刷新。后端原子轮换 refresh 摘要，对刚被轮换的旧值保留短并发冲突窗口，返回 `409 / REFRESH_RACE`，Vue 再读共享 cookie 后尝试一次。窗口外重用按会话风险撤销；响应丢失且轮换 cookie 未送达时重新登录。收到 401 刷新失效时清理内存并回登录；退出撤销即时生效。网络不可达时前端清空本地状态并提示服务端退出待确认。
4. 在 `vite.config.ts` 为真实联调增加 `/api/v1` 代理，自定义目标走本地配置。两个 Playwright 入口独立运行，Mock 保持现有用例，真实入口用 `VITE_USE_MOCK=false`、同源代理和数据库夹具。真实鉴权测试经 HTTPS 入口，验证 Secure cookie 确实被浏览器发送。

## 3. 业务模块对接

| 模块 | Vue 当前依赖与交付重点 |
|---|---|
| CRM | `/companies`、`/contacts`、公司详情各 Tab。公司列表包含 `stats`，按服务端定义的作用域返回；编辑保留版本和变更摘要。Lead Pipeline 复用公司的状态更新，切换为分页或分栏查询。联系人可联系状态由服务端计算，活动与邮件等历史归档后仍可追溯。 |
| 搜索与采集 | `POST /search`、`GET /searches/{id}`、`/search-history`、结果与任务日志。请求保留 `keyword,country,sources,limit,filters` 及扩展筛选；`sources` 冻结为 `GET /sources` 可用的反馈 ID/代码。一个搜索记录下每个已启用来源独立任务。 |
| 数据中心 | `/raw-data`、`/normalized-data`、`/imports`、`/duplicate-reviews`。预检与正式执行重验，原始记录保持可追溯，逐行给新增、关联、疑似重复、跳过和失败及原因，结果能从批次页查回。 |
| 海关 | `/customs/records`、关联、预检和导入，以及公司交易 Tab。交易日期、计量单位、金额币种与来源证据显式返回，真实供应商通过授权样本验证。 |
| 邮件 | `/email-accounts`、`/email-templates`、`/emails/preview`、`/emails/precheck`、`/emails/send`、`/email-send-jobs`、`/email-campaigns`。把预览、审批、作业、投递状态各自落库，批次逐收件人做状态与重检。 |
| 收件与抑制 | `/emails/sync`、`/email-sync-tasks/{id}`、`/emails/{id}/read`、`/resolve-association`、`/mark-handled`、`/suppressions`。先用消息引用链匹配，有歧义进入人工确认。退订、确定永久退信和待处理回复进入停止矩阵。 |
| 跟进 | `/followups`、日历、今日/逾期、完成/暂停/恢复/取消、跟进规则及历史。计划时间保存为时刻，今日/逾期按 Owner 时区从存储状态派生。完成和创建下一步同事务去重。 |
| Dashboard / Analytics | `/dashboard/*`、`/activities`、`/notifications`、`/analytics/*`。指标文档冻结分子、分母、来源归因、归档处理与时区，空分母显示空值，SQL 结果与列表及下钻一致。 |
| AI | 分析、评分、草稿、回复意图及历史。同步 Mock 返回在正式长任务中迁移为 202 + 状态读取。公司等级应用需要带分析 ID 和版本的人工确认，AI 草稿遵循普通发信审批。 |
| Sales / Settings | 机会、询价、报价共用 CRM 归属规则，邮件发送沿用正式发信链路。设置返回脱敏结果，凭据仅写；备份异步并可追踪结果，导出使用明确列白名单。未配置能力在 UI 显示原因。 |

### 并行消费同一接口与大分页

- Lead Generation 与 Data Center 都调用原始详情、导入批次、单条导入，类型有最小视图和扩展视图差异。统一为一个服务端 schema，包含已有调用需要的字段，必要时由模块适配。AI 历史、邮件分析与跟进列表也有共享调用。六处共享路由见 [盘点](ENDPOINT-INVENTORY.md)，冻结时用两个调用方的合约用例验证。
- Vue 公司、联系人、交易导出和 Lead Pipeline 等处有 `size=100000`，搜索结果导出、Sales 和抑制列表也使用大页，邮件选择器使用 `size=1000`。切换前同步改为按条件分页或远程搜索，选中项按 ID 获取，完整导出走专用查询/异步下载；避免对已选择的对象静默截断。公司详情下钻传的 `size=100` 可保留。

## 4. 两条异步契约示例

**搜索受理**。Vue 提交 `POST /api/v1/search` 与 `Idempotency-Key`，后端返回 HTTP 202 和 `Location: /api/v1/searches/{id}`。JSON `data` 保持 `{search,tasks,replayed?}`，字段按 `SearchWithTasks` 冻结。提案状态流为 `PENDING → RUNNING → COMPLETED / PARTIAL_SUCCESS / FAILED / CANCELLED`。复用 Vue 的轮询，在终态停止，取消先置 `cancelRequested`，Worker 检查点确认后进入 `CANCELLED`。存在可用结果且另有来源失败时为部分成功，零结果且来源成功为完成。暂停/恢复及所有聚合边界在 TBD-03 确认后写成转换表。

**邮件受理**。预览接口产生 `previewId` 和不可变指纹，绑定收件人、发件账号、主题、正文、模板版本、附件引用与有效期。Owner 点击确认，`POST /emails/send` 携带 `previewId`、显式批准动作和稳定幂等键。后端记录批准人及快照，事务内写入发送作业与 Outbox，返回 HTTP 202、`Location: /api/v1/email-send-jobs/{id}` 和 `data.status=QUEUED`。修改内容需重新预览并批准。Worker 重检抑制、未处理回复、限额、账号和审批，再执行 SMTP；`ACCEPTED` 表示 SMTP 接受，实际送达依赖可靠供应商事件。发送结果不明为 `UNKNOWN`，由人工核对并留审计。

## 5. 契约冻结与交付物

API-02 建立计划路径 `backend-java/contracts/openapi/pcb-v1.yaml`，每个模块随任务提交对应 schema。每条 operation 含 `operationId`、鉴权、请求参数及必填/可空、完整响应、枚举、错误、幂等、归属和至少一组成功/失败示例。CI 对比服务端 Swagger 生成的 OpenAPI 描述、基线文件及 Vue 生成的 transport 类型，验证有变化的请求与响应。每个功能需有 API 任务编号、合约版本、页面、用例编号和合并/构建证据。破坏性变化随 API 版本或安排兼容窗口，Vue Mock 与真实实现共享 schema 校验样本。
