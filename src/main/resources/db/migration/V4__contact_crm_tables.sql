-- J07：联系人 CRM 模块扩展（API-06）。
-- 依据：contracts/openapi/pcb-v1.yaml 的 ContactRow / ContactPayload / ContactWriteResult /
-- ContactStats / ContactImportPreview / ContactImportResult，api-integration/M1-CONTRACT-FREEZE.md §4.3
-- （K1～K8、联系人校验规则表、CSV 冻结语义）、D-M1-21（批量导入是 M1 唯一幂等操作）。
--
-- 只做增量：V1 的 contacts 表保持不动（不删列、不改列类型），新增列、约束与索引全部为幂等写法，
-- 重复执行安全。

-- ---------------------------------------------------------------------------
-- 1. contacts 补齐契约字段（ContactRow / ContactPayload 有而 V1 没有的列）
-- ---------------------------------------------------------------------------
ALTER TABLE contacts
    ADD COLUMN IF NOT EXISTS source VARCHAR(32),
    ADD COLUMN IF NOT EXISTS source_url TEXT,
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(64);

-- ---------------------------------------------------------------------------
-- 2. 邮箱唯一性口径纠正（D-M1-22）
--
-- V1 的 uk_contacts_owner_email 是「整个 Owner 内邮箱唯一」，与契约「同一公司内邮箱唯一、
-- 跨公司同邮箱只提示不阻断」直接冲突：同一个采购经理同时出现在两家公司是正常业务场景，
-- 全 Owner 唯一会把它变成 409。因此先解绑旧约束，再按公司维度重建部分唯一索引。
-- ---------------------------------------------------------------------------
ALTER TABLE contacts DROP CONSTRAINT IF EXISTS uk_contacts_owner_email;

-- 同公司内未归档联系人邮箱唯一，大小写不敏感；归档行不占位（归档后可再次录入同一邮箱）。
CREATE UNIQUE INDEX IF NOT EXISTS uk_contacts_company_email_active
    ON contacts (owner_id, company_id, lower(email))
    WHERE email IS NOT NULL AND archived_at IS NULL;

-- ---------------------------------------------------------------------------
-- 3. 枚举冻结（非法值由 CHECK 兜底，接口层先翻译成 422 / 409）
--    source         = ContactSource 4 值；
--    email_status   = EmailVerificationStatus 5 值（无邮箱为 NULL，D-M1-09）；
--    version        >= 0（新建写 1，契约 minimum 1）。
-- ---------------------------------------------------------------------------
ALTER TABLE contacts ADD CONSTRAINT ck_contacts_source
    CHECK (source IS NULL OR source IN ('WEBSITE', 'CSV_IMPORT', 'MANUAL', 'EXHIBITION'));
ALTER TABLE contacts ADD CONSTRAINT ck_contacts_email_status
    CHECK (email_status IS NULL OR email_status IN
        ('VALID', 'UNVERIFIED', 'INVALID', 'BOUNCED', 'UNSUBSCRIBED'));
ALTER TABLE contacts ADD CONSTRAINT ck_contacts_version CHECK (version >= 0);
ALTER TABLE contacts ADD CONSTRAINT ck_contacts_linkedin_url
    CHECK (linkedin_url IS NULL OR linkedin_url ~ '^https://(www\.)?linkedin\.com/(in|company)/');

-- ---------------------------------------------------------------------------
-- 4. 列表/统计索引
--    默认列表只取未归档行，统计与资格过滤按 owner + archived_at 走部分索引；
--    归档 tab 走 (owner_id, archived_at) 全量索引。
-- ---------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_contacts_owner_archived
    ON contacts (owner_id, archived_at);
CREATE INDEX IF NOT EXISTS idx_contacts_owner_company_active
    ON contacts (owner_id, company_id) WHERE archived_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_contacts_owner_email
    ON contacts (owner_id, lower(email)) WHERE email IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_contacts_owner_name
    ON contacts (owner_id, full_name);
CREATE INDEX IF NOT EXISTS idx_contacts_owner_job_title
    ON contacts (owner_id, job_title) WHERE archived_at IS NULL;

-- ---------------------------------------------------------------------------
-- 5. 批量导入批次表（ContactImportResult.id 的持久化形态，M1 唯一幂等操作的落库证据）
--    幂等作用域本身仍由 idempotency_records 承担（D-M1-21），本表只记录批次结果，
--    便于审计「这一批导入了什么、失败几条」，不复制幂等语义。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS contact_import_batches (
    id              BIGINT       NOT NULL,
    owner_id        BIGINT       NOT NULL,
    file_name       VARCHAR(255) NOT NULL,
    source          VARCHAR(32)  NOT NULL,
    license         VARCHAR(255) NOT NULL,
    total_rows      INT          NOT NULL DEFAULT 0,
    created_rows    INT          NOT NULL DEFAULT 0,
    failed_rows     INT          NOT NULL DEFAULT 0,
    status          VARCHAR(32)  NOT NULL,
    idempotency_key VARCHAR(128),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ,
    CONSTRAINT pk_contact_import_batches PRIMARY KEY (id),
    CONSTRAINT ck_contact_import_batches_source CHECK (source IN
        ('WEBSITE', 'CSV_IMPORT', 'MANUAL', 'EXHIBITION')),
    CONSTRAINT ck_contact_import_batches_status CHECK (status IN
        ('COMPLETED', 'PARTIAL_SUCCESS', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_contact_import_batches_owner
    ON contact_import_batches (owner_id, created_at DESC);
