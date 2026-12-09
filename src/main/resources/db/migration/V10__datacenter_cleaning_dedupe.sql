-- J12：数据中心（API-08）—— 标准化版本、人工去重、导入批次行级账本。
-- 依据：api-integration/API-CONTRACT.md §3「数据中心」、front-vue/src/types/datacenter.ts、
-- ui/prototype/assets/mock-datacenter.js 的清洗/去重/导入语义（PRD §8 去重顺序：域名 → 名称+国家 → 邮件域名 → 电话 → 人工）。
--
-- 只做增量：raw_data / import_batches 已存在的列不动，新表全部 IF NOT EXISTS。

-- ---------------------------------------------------------------------------
-- 1. raw_data：拒绝原因（REJECTED 状态的记录保留可读的原因，人工可 REOPEN）
-- ---------------------------------------------------------------------------
ALTER TABLE raw_data ADD COLUMN IF NOT EXISTS rejected_reason TEXT;

-- ---------------------------------------------------------------------------
-- 2. 标准化版本（normalized_versions）：每条原始记录的可变清洗账本。
--    version 从 1 起递增；每次清洗/人工更正写新版本永不覆盖（原始记录保持可追溯）。
--    status 与清洗结果一致：PENDING（无版本）/ CLEANED / FAILED。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS normalized_versions (
    id          BIGINT PRIMARY KEY,
    owner_id    BIGINT       NOT NULL,
    raw_id      BIGINT       NOT NULL,
    version     INT          NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    fields      JSONB        NOT NULL,
    issues      JSONB        NOT NULL DEFAULT '[]',
    changes     JSONB        NOT NULL DEFAULT '[]',
    overrides   JSONB        NOT NULL DEFAULT '{}',
    manual      JSONB        NOT NULL DEFAULT '[]',
    rules       JSONB        NOT NULL DEFAULT '{}',
    rule_version VARCHAR(64) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_normalized_versions_raw_version UNIQUE (raw_id, version),
    CONSTRAINT ck_normalized_versions_status CHECK (status IN ('PENDING', 'CLEANED', 'FAILED'))
);
CREATE INDEX IF NOT EXISTS idx_normalized_versions_owner_raw
    ON normalized_versions (owner_id, raw_id, version DESC);

-- ---------------------------------------------------------------------------
-- 3. 人工去重复核（duplicate_review_cases + duplicate_decisions）
--    type：INCOMING（导入流：新原始记录 vs 已有公司）/ CRM_PAIR（CRM 内两公司）。
--    status：OPEN / RESOLVED / CLOSED（AUTO_CLOSED 归档连带关闭）。
--    a / b 以 JSONB 快照落库（处置时保留当时双方形态，来源回溯可读）。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS duplicate_review_cases (
    id          BIGINT PRIMARY KEY,
    owner_id    BIGINT       NOT NULL,
    type        VARCHAR(16)  NOT NULL,
    status      VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    score       INT          NOT NULL DEFAULT 0,
    confidence  VARCHAR(8)   NOT NULL DEFAULT 'Low',
    evidence    JSONB        NOT NULL DEFAULT '[]',
    a           JSONB        NOT NULL,
    b           JSONB        NOT NULL,
    a_company_id BIGINT,
    b_raw_id    BIGINT,
    b_company_id BIGINT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_drc_type CHECK (type IN ('INCOMING', 'CRM_PAIR')),
    CONSTRAINT ck_drc_status CHECK (status IN ('OPEN', 'RESOLVED', 'CLOSED')),
    CONSTRAINT ck_drc_confidence CHECK (confidence IN ('High', 'Medium', 'Low'))
);
CREATE INDEX IF NOT EXISTS idx_drc_owner_status ON duplicate_review_cases (owner_id, status);
CREATE INDEX IF NOT EXISTS idx_drc_owner_created ON duplicate_review_cases (owner_id, created_at DESC);

CREATE TABLE IF NOT EXISTS duplicate_decisions (
    id          BIGINT PRIMARY KEY,
    owner_id    BIGINT       NOT NULL,
    case_id     BIGINT       NOT NULL,
    action      VARCHAR(16)  NOT NULL,
    at          TIMESTAMPTZ  NOT NULL,
    by_user_id BIGINT,
    note        TEXT,
    fields      JSONB,
    result      JSONB,
    CONSTRAINT fk_dd_case FOREIGN KEY (case_id) REFERENCES duplicate_review_cases (id),
    CONSTRAINT ck_dd_action CHECK (action IN ('KEEP_A', 'KEEP_B', 'MERGE', 'DIFFERENT', 'AUTO_CLOSED'))
);
CREATE INDEX IF NOT EXISTS idx_dd_case ON duplicate_decisions (case_id);

-- ---------------------------------------------------------------------------
-- 4. import_batches：补齐 Vue ImportBatchView 需要的列。
--    status 由行级账本推导：PROCESSING → COMPLETED / PARTIAL_SUCCESS / FAILED。
-- ---------------------------------------------------------------------------
ALTER TABLE import_batches
    ADD COLUMN IF NOT EXISTS status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
    ADD COLUMN IF NOT EXISTS file_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS delimiter VARCHAR(8),
    ADD COLUMN IF NOT EXISTS unknown_columns JSONB NOT NULL DEFAULT '[]',
    ADD COLUMN IF NOT EXISTS rule_version VARCHAR(64),
    ADD COLUMN IF NOT EXISTS finished_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS entity VARCHAR(32),
    ADD COLUMN IF NOT EXISTS source VARCHAR(255),
    ADD COLUMN IF NOT EXISTS license TEXT,
    ADD COLUMN IF NOT EXISTS file_error TEXT,
    ADD COLUMN IF NOT EXISTS by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS encoding VARCHAR(16);
ALTER TABLE import_batches
    ADD CONSTRAINT ck_import_batches_status CHECK (status IN
        ('PROCESSING', 'COMPLETED', 'PARTIAL_SUCCESS', 'FAILED'));

-- ---------------------------------------------------------------------------
-- 5. import_batch_rows：批次行级账本（结果能从批次页查回，逐行新增/关联/疑似重复/跳过/失败）。
--    outcome 与原型一致：CREATED / LINKED / REVIEW / SKIPPED / FAILED。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS import_batch_rows (
    id          BIGINT PRIMARY KEY,
    owner_id    BIGINT       NOT NULL,
    batch_id    BIGINT       NOT NULL,
    row_no      INT          NOT NULL,
    raw_id      BIGINT,
    label       VARCHAR(255),
    outcome     VARCHAR(16)  NOT NULL,
    message     TEXT,
    company_id  BIGINT,
    case_id     BIGINT,
    values      JSONB,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_ibr_batch FOREIGN KEY (batch_id) REFERENCES import_batches (id),
    CONSTRAINT ck_ibr_outcome CHECK (outcome IN ('CREATED', 'LINKED', 'REVIEW', 'SKIPPED', 'FAILED'))
);
CREATE INDEX IF NOT EXISTS idx_ibr_batch_row ON import_batch_rows (batch_id, row_no);
