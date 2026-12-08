# Vue ⇄ Java 契约兼容报告（J02 交付）

> 对应任务：`JAVA-IMPLEMENTATION-TASKS.md` §J02 完成标准第 2 条——「OpenAPI 校验、Vue transport 类型对照与兼容 diff，明确未知枚举 / null / 缺字段的处理」。
> 对应台账：API-02.03（Q-01、Q-35）。
> 契约本体：[`contracts/openapi/pcb-v1.yaml`](../contracts/openapi/pcb-v1.yaml)（32 个 operation / 99 个 schema / 20 个错误键）。
> 本文只记录**差异与处理口径**，不复制契约内容；冲突时以契约为准。

---

## 1. 结论摘要

| 结论 | 证据 |
|---|---|
| 成功封套三方一致：`{code:200,message:"success",data,timestamp}`，`code` 恒为 200，201/202 只出现在 HTTP 状态行 | `pcb-v1.yaml` `ApiEnvelopeBase`；`platform/web/ApiResponse.java`；`front-vue/src/api/http.ts` 响应拦截器只在 `body.code === 200` 时解包 |
| 错误封套三方一致：`{code,message,data:null,timestamp,details.errorKey,details.fieldErrors[]}`，且 `code` 是**真实 HTTP 状态码数字**（不是 200） | `ErrorResponse` schema；`ApiErrorResponse.java`；`front-vue/src/api/errors.ts` `isErrorEnvelope` |
| 字段级错误已从「`details.field` 单对象」改为「`details.fieldErrors[]` 数组」，Vue Mock 与本轮单测同步 | 冻结记录 D-M1-25；`front-vue/src/mock/handlers/auth.ts` |
| 20 个错误键在 Java 枚举、OpenAPI enum、Vue `ERROR_KEYS` 三处逐一对应，且顺序一致 | `validate_contract.py` 的 error-key 断言；`front-vue/tests/unit/api/http.spec.ts` 的「20 键双语」用例 |
| 未知键 / 未知枚举 / 缺字段三条处理口径已固定并写下（见 §5） | 契约 `ErrorDetails.additionalProperties: true` + `front-vue/src/api/errors.ts` 的宽松解析 |
| 与 Vue 的其余 13 项结构性差异（V1、V2、V4～V12、V14）**不是本轮能消除的**，已在 §6 逐条注明归属编号 | 冻结记录 §7 |

**本轮（J02）实际消除的 Vue 差异：V3（登录错误体形状）与 V13（Vite 代理）。** 其余按冻结记录的编号顺序留给 J05～J08。

---

## 2. 契约与本轮改动文件对照

| 契约位置 | Java 落点 | Vue 落点 |
|---|---|---|
| `ApiEnvelopeBase` / `*Envelope` / `NullEnvelope` | `platform/web/ApiResponse.java` | `src/api/http.ts`（解包 `body.data`） |
| `ErrorResponse` / `ErrorDetails` / `FieldError` | `platform/web/ApiErrorResponse.java`、`platform/web/ErrorDetails.java`、`platform/error/FieldErrorItem.java` | `src/api/errors.ts`（`ApiError`、`readFieldErrors`） |
| `ErrorKey`（20 值枚举） | `platform/error/ErrorKey.java` | `src/api/errors.ts` 的 `ERROR_KEYS`；`src/i18n/locales/*/common.ts` 的 `common.errors.key.*` |
| `PageMeta` + `page`/`size` 参数 | `platform/web/PageRequest.java`、`PageResult.java` | 页面已有的 `size:10` 显式传参（D-M1-11） |
| 排序白名单（D-M1-14 / D-M1-15） | `platform/web/SortWhitelist.java` | 表头 `sort` 拼串（`field,asc\|desc`） |
| `security: [{bearerAuth: []}]` | `platform/config/OpenApiConfiguration.java` | `src/api/http.ts` 注入 `Authorization: Bearer` |
| 开发代理（V13） | —（后端只认 `Origin`） | `front-vue/vite.config.ts` |

---

## 3. 逐字段类型对照（`CompanyRow` / `ContactRow` / `PageMeta`）

只列**容易在两侧写错**的字段；完整字段见契约 schema。

| 字段 | 契约（pcb-v1.yaml） | Vue 现状（`src/types/crm.ts`） | 本轮是否处理 | 处理编号 |
|---|---|---|---|---|
| `id`（公司/联系人） | `string`，不透明 | `number`（公司）、`"CT-n"` 字符串（联系人） | ❌ 未改，属 J06/J07 | V4、V5 |
| `companyId` | `string` | `number` | ❌ | V4 |
| `createdAt` / `updatedAt`（联系人） | `date-time` 字符串 | `number`（epoch 毫秒） | ❌ | V6 |
| `annualRevenue` | 十进制**字符串** + `revenueCurrency` | 已是字符串 | ✅ 一致 | D-M1-08 |
| `leadScore` / `completeness` / `contacts` / `openFollowups` / `version` | `integer` | `number` | ✅ 一致 | — |
| `archived` / `pcbRelated` | `boolean` | `boolean` | ✅ 一致 | — |
| `leadGrade` / `leadStatus` / `source` / `emailStatus` | 字符串枚举，未知为 `null` | 同（未知为 `null`） | ✅ 一致 | D-M1-09、Q-32 |
| 未知/未采集值 | `null`（`nullable: true`），不得用 `0`/`''`/`'N/A'` 冒充 | 已按 `null` 渲染 | ✅ 一致 | D-M1-09 |
| 空集合 | `[]`（`records: []`、`total: 0`） | 同 | ✅ 一致 | D-M1-09 |
| `crossCompanyEmail` | `string[]` | `string[]`（TS 类型） | ✅ 本轮按 TS 修正契约 | — |

> 契约侧的两处修正记录：`ContactRow.crossCompanyEmail` 由误写的 `boolean` 改为 `string[]`，`emailStatus` 补 `nullable`。改契约而非改前端，理由是前端 TS 类型与页面渲染在此处一致且已被现有 445 个单测固定。

---

## 4. 错误响应兼容差异（重点）

### 4.1 已解决：`details.field` → `details.fieldErrors[]`

| | 旧（Vue Mock，J01 前的现状） | 新（契约 + 本轮实现） |
|---|---|---|
| 形状 | `details: { field: "email" }` | `details: { errorKey: "VALIDATION_FAILED", fieldErrors: [{field,errorKey,message}] }` |
| Vue 消费点 | `LoginView.vue` 直接读 `details.field` | `ApiError.fieldMessage('email')` → `errorText.ts` 本地化 |
| 兼容策略 | — | `readFieldErrors()` 丢弃无 `message` 的条目；`errorKey` 缺失时退化为「按状态码 + 服务端 message」 |

`GlobalSearchView.vue:344` 同时接受新 `fieldErrors` 与旧的裸数组（`Array.isArray(details) ? details : []`），是为了让 Mock 未覆盖到的历史分支不至于直接抛错；真实后端上线后该分支自然失效。

### 4.2 已解决：`UNSUPPORTED_SORT` / `PAGE_SIZE_EXCEEDED` 的 `details` 形状

| 错误键 | Java 早期实现（已废弃） | 契约示例 | 本轮改为 |
|---|---|---|---|
| `UNSUPPORTED_SORT` | `details: {errorKey, sort, allowed:[...]}` | `details: {errorKey, fieldErrors:[{field:"sort",errorKey:"UNSUPPORTED_SORT",message:"allowed fields are ..."}]}` | 与契约一致 |
| `PAGE_SIZE_EXCEEDED` | `details: {errorKey, size, maxSize}` | `details: {errorKey, maxSize}` | `{errorKey, maxSize, fieldErrors:[{field:"size",...}]}` |

理由：同一语义只留一种形状。`fieldErrors` 的 `field` 让前端能把错误挂到「每页条数」输入框上；`maxSize` 保留在顶层是因为它是**页面需要渲染的建议值**而不是字段错误描述。`TransportContractTest.unsupportedSort` 现在断言 `details` 顶层**没有** `sort`/`allowed`，防止回退。

### 4.3 `message` 语言：英文单句

契约 `message` 写明「英文单句说明」，示例全部英文；Vue 的展示文案走 `common.errors.key.*` 本地化。因此 Java 侧所有面向客户端的 `message` 本轮统一改为英文，中文只保留在**日志**与 Vue 文案层。

`TransportContractTest.errorMessagesAreEnglish` 用一个正则 `[\u4e00-\u9fff]` 扫 7 个错误响应体（422/404/409/500/422×2/401）的主 `message` 与 `fieldErrors[].message`，作为回归闸门。

---

## 5. 未知枚举 / null / 缺字段：三条硬口径

| 场景 | 服务端行为 | Vue 行为 | 证据 |
|---|---|---|---|
| **未知枚举值**（模型升级后新增的 `errorKey`、`leadGrade` 等） | 只会新增，不会复用旧值；旧值语义不变 | `errorKey` 不在 `ERROR_KEYS` 里时不报错，回退到服务端 `message`（`errorKeyText` 返回 `undefined` → `apiErrorText` 用 `message`） | `http.spec.ts`「未知键 `FUTURE_KEY_2030`」 |
| **`null`（未知/未采集）** | 字段**保留**并输出 `null`，不省略、不用 `0`/`''`/`false` 冒充 | 渲染为「—」，不参与排序/聚合计算 | D-M1-09；`SuccessEnvelope` 示例里 `region:null`、`revenueSource:null` |
| **缺字段**（契约里没声明的键，或 `details` 里的端点上下文） | `ErrorDetails.additionalProperties: true`，可自由追加 `currentVersion`/`companyId`/`maxSize` 等 | 客户端**必须忽略**不认识的键而不是报错；`ApiError.details` 保留原始对象，需要时才取 | 契约 `ErrorDetails` 描述；`readErrorKeys` 只挑已知键 |

补充：成功封套里 `data: null` 表示「无数据」（如归档接口返回空体），与「字段缺失」不是一回事——`ApiResponse` 用 `@JsonInclude(ALWAYS)` 保证 `data` 字段始终出现，避免 Vue 的 `body.data === undefined` 与 `null` 两种语义混用。

---

## 6. 未消除的 Vue 差异（按冻结记录 §7 归属）

| # | 差异 | 本轮状态 | 归属 |
|---|---|---|---|
| V1 | 登录态改由 `GET /auth/me` 恢复 | 未动 | J05 |
| V2 | 补 `csrf`/`me`/`refresh` 三方法 | 未动 | J05 |
| V3 | 登录错误体 `details.field` → `fieldErrors[]` | **✅ 本轮完成**（Mock + 单测 + LoginView） | J02 / J05 复核 |
| V4 | 公司 `id` `number` → `string` | 未动 | J06 |
| V5 | 联系人 `id` 去 `CT-` 前缀 | 未动 | J07 |
| V6 | 联系人时间字段改 ISO 字符串 | 未动 | J07 |
| V7 | 保留前端显式 `size:10` | **✅ 本轮确认不改服务端默认** | J02 记录 / J06、J07 沿用 |
| V8 | 两处 `size:100000` 消除 | 未动 | J06/J07 |
| V9 | 公司子资源越界调用禁用 | 未动 | J06/J08 |
| V10 | `totalContacts` 取联系人表计数 | 未动 | J06 |
| V11 | 去掉 `Number(route.params.id)` | 未动 | J06 |
| V12 | 空值同口径 | **✅ 契约侧已固化**（D-M1-09），页面逐字段核对留 J06/J07 | J02 / J06、J07 |
| V13 | Vite 代理 | **✅ 本轮完成**（`/api` → `VITE_PROXY_TARGET`，默认 `http://127.0.0.1:8080`） | J02 |
| V14 | 组件签名 `companyId: number` → `string` | 未动 | J07 |

> V13 的一个细节：代理使用 `changeOrigin: false`，让上游看到浏览器真实 `Origin`。契约 D-M1-27 要求写操作校验同源 `Origin`，而 `changeOrigin: true` 会把 `Host` 改成后端地址，使开发期的同源校验结论与生产（Nginx 反代）不一致。
>
> V7 的一个细节：前端 `size:10` 与服务端默认 `20` 并存是**有意**的，不是缺陷。契约把 `size` 默认值定在服务端，页面显式传值优先，两者互不覆盖。

---

## 7. 兼容性检查怎么做（可复跑）

```powershell
# 1) 契约自身合法性 + 错误键与冻结集合一致
python contracts/openapi/validate_contract.py

# 2) 契约 ⇄ 运行时 /v3/api-docs 机器比对（J06 前允许「未实装」差异，不允许形状漂移）
#    先起服务：java -jar target\pcb-lead-intelligence.jar --server.port=18080
python contracts/openapi/compare_runtime.py --url http://127.0.0.1:18080/v3/api-docs

# 3) Vue 侧类型与错误适配
cd ..\front-vue
npm.cmd run test -- tests/unit/api/http.spec.ts
npm.cmd run typecheck
```

`compare_runtime.py` 的判据：**ErrorKey 枚举集合、封套字段、securitySchemes、顶层 security、OpenAPI 方言（3.0 vs 3.1）、info.version** 六类差异一律失败；「契约声明但 J06 前未实装」与「运行时多出的未登记路径」只计数不失败（后者会在 J06 起变成需要处理的技术债）。

**方言这一条是本轮实测补上的**：springdoc 默认输出 `openapi: 3.1.0`，而契约冻结在 `3.0.3`。3.1 取消了 `nullable` 关键字，第 5 节「未知值一律 `null`」的字段在 3.1 文档里无法表达可空性，据此生成的 TypeScript 类型会退化成非空——等到 J06 真做类型生成时才发现就晚了。现已在 `application.yml` 固定 `springdoc.api-docs.version: openapi_3_0`（运行时输出 `3.0.1`），并由 `ApiSkeletonSmokeTest.openApiDialectMatchesContract` 守卫。

---

## 8. 遗留与风险

1. **`compare_runtime.py` 目前对「已实装路径」的形状只做顶层检查**，没有逐 operation 比对 `data` schema。J06 第一个业务端点落地后需要扩展为「实装路径必须参数与响应均匹配」，否则漂移会在后续任务里悄悄累积。
2. **`details.fieldErrors[].errorKey` 存在两套词汇**：Bean Validation 归类（`REQUIRED`/`INVALID_FORMAT`/`OUT_OF_RANGE` 等）与传输层键（`UNSUPPORTED_SORT`/`UNSUPPORTED_FILTER`，见契约示例）。前端一律用外层 `details.errorKey` 分支、用 `field` 定位输入框即可，不必依赖内层词汇；但如果后续要让前端按内层词汇做差异化提示，需要先把这两套词汇在契约里显式列出。
3. **Vue 尚未生成类型**：本轮是人工对照 + 单测固定，未引入 `openapi-typescript`。生成流程建议随 J06 一起落地，否则 V4/V5 的 `id` 类型改动仍要靠人肉检查。
4. **`errorText.ts` 的中文文案**是 Vue 侧新增的 20 条，需在 J05 联调时与实际后端错误场景再核对一遍措辞是否覆盖（当前只按错误键给通用句）。
