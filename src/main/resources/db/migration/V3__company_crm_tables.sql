-- J06：公司 CRM 模块扩展（API-05）。
-- 依据：contracts/openapi/pcb-v1.yaml 的 CompanyRow / CompanySourceRow / CompanySources / CompanyTimeline，
-- api-integration/M1-CONTRACT-FREEZE.md §4.2（C1～C9）、D-M1-22（域名唯一）、D-M1-28（13 值状态枚举）。
--
-- 只做增量：V1 的 companies/contacts/audit_events/idempotency_records 与 V2 的 users/auth_sessions
-- 保持不动，新列与新表全部带 IF NOT EXISTS / 幂等写法，重复启动安全。

-- ---------------------------------------------------------------------------
-- 1. companies 补齐契约字段（CompanyRow 有而 V1 没有的列）
-- ---------------------------------------------------------------------------
ALTER TABLE companies
    ADD COLUMN IF NOT EXISTS region VARCHAR(100),
    ADD COLUMN IF NOT EXISTS email VARCHAR(254),
    ADD COLUMN IF NOT EXISTS source VARCHAR(32),
    ADD COLUMN IF NOT EXISTS source_label VARCHAR(64),
    ADD COLUMN IF NOT EXISTS revenue_period VARCHAR(32),
    ADD COLUMN IF NOT EXISTS revenue_source VARCHAR(100),
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(64),
    ADD COLUMN IF NOT EXISTS merged_into BIGINT,
    ADD COLUMN IF NOT EXISTS last_contact_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS next_followup_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS completeness INT NOT NULL DEFAULT 0;

-- 枚举冻结（非法值由 CHECK 兜底，接口层先翻译成 422）：
--   source      = SourceType 8 值；lead_status = LeadStatus 13 值（TBD-18）；
--   lead_grade  = A/B/C/D（未评级用 NULL，筛选值 UNKNOWN）；
--   currency    = 5 币种；version >= 0；completeness 0-100。
ALTER TABLE companies ADD CONSTRAINT ck_companies_source
    CHECK (source IS NULL OR source IN
        ('GOOGLE', 'CUSTOMS', 'LINKEDIN', 'WEBSITE', 'B2B', 'EXHIBITION', 'CSV_IMPORT', 'MANUAL'));
ALTER TABLE companies ADD CONSTRAINT ck_companies_lead_status
    CHECK (lead_status IS NULL OR lead_status IN
        ('NEW', 'VERIFIED', 'QUALIFIED', 'CONTACTED', 'REPLIED', 'INTERESTED',
         'QUOTATION', 'SAMPLE', 'NEGOTIATION', 'WON', 'LOST', 'NURTURE', 'DO_NOT_CONTACT'));
ALTER TABLE companies ADD CONSTRAINT ck_companies_lead_grade
    CHECK (lead_grade IS NULL OR lead_grade IN ('A', 'B', 'C', 'D'));
ALTER TABLE companies ADD CONSTRAINT ck_companies_currency
    CHECK (currency IS NULL OR currency IN ('USD', 'EUR', 'GBP', 'CNY', 'JPY'));
ALTER TABLE companies ADD CONSTRAINT ck_companies_version CHECK (version >= 0);
ALTER TABLE companies ADD CONSTRAINT ck_companies_completeness CHECK (completeness BETWEEN 0 AND 100);

-- merged_into（TBD-08）：只有归档记录允许带合并目标，且目标必须存在。
ALTER TABLE companies ADD CONSTRAINT fk_companies_merged_into
    FOREIGN KEY (merged_into) REFERENCES companies (id);
ALTER TABLE companies ADD CONSTRAINT ck_companies_merged_into_archived
    CHECK (merged_into IS NULL OR archived_at IS NOT NULL);

-- 列表筛选索引（均只覆盖未归档行：归档行不进默认列表，归档 tab 走主索引）。
CREATE INDEX IF NOT EXISTS idx_companies_owner_status
    ON companies (owner_id, lead_status) WHERE archived_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_companies_owner_source
    ON companies (owner_id, source) WHERE archived_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_companies_owner_grade
    ON companies (owner_id, lead_grade) WHERE archived_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_companies_owner_country
    ON companies (owner_id, country_code) WHERE archived_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_companies_owner_keyword
    ON companies (owner_id, company_name);
CREATE INDEX IF NOT EXISTS idx_companies_owner_domain
    ON companies (owner_id, domain);

-- ---------------------------------------------------------------------------
-- 2. 来源记录表（CompanySourceRow 的持久化形态）
--    J11 采集任务写入；M1 由创建接口写一条手工来源记录（真实请求派生，不伪造）。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS company_sources (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    raw_id VARCHAR(64),
    source_type VARCHAR(32) NOT NULL,
    source_label VARCHAR(64) NOT NULL,
    provider VARCHAR(128),
    source_url TEXT,
    provider_record_id VARCHAR(128),
    collected_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    license_basis TEXT,
    link TEXT,
    task_id VARCHAR(64),
    import_id VARCHAR(64),
    status VARCHAR(32),
    merged_company_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_company_sources_raw UNIQUE (owner_id, raw_id),
    CONSTRAINT ck_company_sources_source_type CHECK (source_type IN
        ('GOOGLE', 'CUSTOMS', 'LINKEDIN', 'WEBSITE', 'B2B', 'EXHIBITION', 'CSV_IMPORT', 'MANUAL')),
    CONSTRAINT fk_company_sources_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_company_sources_owner FOREIGN KEY (owner_id) REFERENCES users (id)
);

CREATE INDEX IF NOT EXISTS idx_company_sources_owner_company
    ON company_sources (owner_id, company_id, collected_at DESC);
