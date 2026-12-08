# 迁移脚本目录。Flyway 只从这里读取版本化脚本（V<version>__<description>.sql）。
#
# J00 只交付目录与装配，不写任何业务表：M1 的表结构由 J03 起按冻结的 API-CONTRACT.md 落地。
# 迁移进程（app.role=migration）是唯一迁移入口，API 与 Worker 不自动迁移。

## 已交付

### V1__root_and_core_tables.sql（J03 / API-04.01）

| 表 | 用途 | 关键约束 / 索引 |
| --- | --- | --- |
| `audit_events` | 公共审计：归属内实体变更流水（before/after JSONB） | PK(id)；`idx_audit_events_owner_entity (owner_id, entity_type, entity_id, occurred_at DESC)` |
| `idempotency_records` | 幂等持久化：作用域 `(owner_id, operation_id, idempotency_key)` 唯一 | `uk_idempotency_scope` 唯一约束；`ck_idempotency_status` CHECK（IN_PROGRESS/COMPLETED/FAILED）；`idx_idempotency_expires (expires_at)` 供过期清理 |
| `companies` | M1 核心业务表（docs/DATABASE.md + TBD-05/TBD-28 补列） | PK(id)；`uk_companies_owner_domain (owner_id, domain)`（DUPLICATE_DOMAIN 前置约束）；`idx_companies_owner_created (owner_id, created_at DESC)` |
| `contacts` | M1 核心业务表（docs/DATABASE.md + TBD-28 补列） | PK(id)；`fk_contacts_company` 外键；`uk_contacts_owner_email (owner_id, email)`；`idx_contacts_owner_company (owner_id, company_id)` |

归属与版本约定（API-CONTRACT.md §5）：所有业务表含 `owner_id`（归属隔离，跨 Owner 统一 NOT_FOUND）、
`version`（乐观并发，更新须 `WHERE owner_id=? AND version=?`，未命中即 STALE_VERSION）、
`created_at/updated_at`（timestamptz UTC）、`archived_at/archived_reason`（软归档，不级联删除）。

### 后续增量迁移（V2+）

会话表（auth_sessions）与其余业务表（lead_sources、raw_data、company_sources、crawl_tasks、
email_*、followup_* 等）由 J04 起的任务按同一约定增量迁移；本目录只允许新增 `V<n>__*.sql`，
禁止修改已发布的 V1。

## INDEX 方案

- 列表查询的主索引一律 `(owner_id, <业务时间或排序列>)`：归属隔离是查询第一条件，
  避免跨 Owner 全表扫描；M1 列表按 `created_at DESC`，后续按各自业务键。
- 幂等按作用域唯一索引精确点查；过期清理按 `expires_at` 走 `idx_idempotency_expires`。
- 审计按 `(owner_id, entity_type, entity_id, occurred_at DESC)` 覆盖实体历史查询。
- 新增索引须先在真实 PostgreSQL 上以 EXPLAIN 验证查询计划（TEST-PLAN.md M1 集成），
  不为未验证的查询提前建索引。

## 事务用途（J03 幂等写入的边界）

1. **认领（claim）**：`idempotency_records` 插入 IN_PROGRESS 独立提交——并发同键请求
   读到已提交记录返回 IDEMPOTENCY_IN_PROGRESS（409），不互相阻塞。
2. **执行**：业务写入与幂等记录 COMPLETED 结算在同一事务提交（DataSourceTransactionManager +
   TransactionTemplate），任一失败整体回滚，不留半写。
3. **失败结算**：业务事务回滚后另起事务把记录标 FAILED，同键同体重试可重新认领。
4. **审计**：业务事务内同事务写 audit_events，随业务一起提交或回滚。
