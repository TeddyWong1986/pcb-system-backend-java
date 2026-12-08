-- J03 / API-04.01：Owner 根表、公共审计与幂等持久化，以及 M1 核心业务表。
--
-- 归属与版本约束约定（api-integration/API-CONTRACT.md §5）：
--   * 稳定主键：BIGINT，应用层生成（MyBatis-Plus id-type=assign_id）；
--   * owner_id：归属隔离列，跨 Owner 访问统一按 NOT_FOUND 处理；
--   * version：乐观并发版本列，更新必须带 WHERE owner_id=? AND version=?，
--     影响行数为 0 视为 STALE_VERSION（409）；
--   * created_at / updated_at：TIMESTAMPTZ，UTC，由应用显式维护；
--   * archived_at / archived_reason：软归档列，业务历史保留，不用级联删除。
--
-- 会话表与其余业务表（lead_sources、raw_data、email_* 等）由后续任务增量迁移（V2+），
-- 本迁移只建根表与 M1 纵向切片需要的 companies / contacts。

-- ---------------------------------------------------------------------
-- 公共审计表：记录归属内的实体变更（Q-02 约束证据之一）
-- ---------------------------------------------------------------------
CREATE TABLE audit_events (
    id            BIGINT       NOT NULL,
    owner_id      BIGINT       NOT NULL,
    entity_type   VARCHAR(64)  NOT NULL,
    entity_id     BIGINT       NOT NULL,
    action        VARCHAR(64)  NOT NULL,
    actor_id      BIGINT,
    request_id    VARCHAR(64),
    before_data   JSONB,
    after_data    JSONB,
    occurred_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_audit_events PRIMARY KEY (id)
);

CREATE INDEX idx_audit_events_owner_entity
    ON audit_events (owner_id, entity_type, entity_id, occurred_at DESC);

-- ---------------------------------------------------------------------
-- 幂等记录表：作用域 (owner_id, operation_id, idempotency_key) 唯一约束。
-- API-CONTRACT.md §6：唯一约束与业务记录在同一事务提交；
-- status 取值 IN_PROGRESS / COMPLETED / FAILED，重试窗口 >= 72 小时。
-- ---------------------------------------------------------------------
CREATE TABLE idempotency_records (
    id                  BIGINT       NOT NULL,
    owner_id            BIGINT       NOT NULL,
    operation_id        VARCHAR(64)  NOT NULL,
    idempotency_key     VARCHAR(128) NOT NULL,
    method              VARCHAR(8)   NOT NULL,
    path                VARCHAR(256) NOT NULL,
    request_fingerprint VARCHAR(64)  NOT NULL,
    status              VARCHAR(16)  NOT NULL,
    response_status     INT,
    response_body      JSONB,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_scope
        UNIQUE (owner_id, operation_id, idempotency_key),
    CONSTRAINT ck_idempotency_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_idempotency_expires ON idempotency_records (expires_at);

-- ---------------------------------------------------------------------
-- M1 核心业务表：companies（docs/DATABASE.md + TBD-05/TBD-28 补列）
-- ---------------------------------------------------------------------
CREATE TABLE companies (
    id               BIGINT       NOT NULL,
    owner_id         BIGINT       NOT NULL,
    company_name     VARCHAR(255) NOT NULL,
    normalized_name VARCHAR(255),
    legal_name       VARCHAR(255),
    website          VARCHAR(512),
    domain           VARCHAR(255),
    country_code     CHAR(2),
    country_name     VARCHAR(128),
    city             VARCHAR(128),
    address          VARCHAR(512),
    industry         VARCHAR(128),
    company_type     VARCHAR(64),
    employee_size    VARCHAR(64),
    annual_revenue   NUMERIC(18,2),            -- TBD-05：金额 numeric + 币种
    currency         CHAR(3)      NOT NULL DEFAULT 'USD',
    description      TEXT,
    products         JSONB,
    pcb_related      BOOLEAN      NOT NULL DEFAULT FALSE,
    lead_score       INT,
    lead_grade       VARCHAR(4),
    lead_status      VARCHAR(32),
    state            VARCHAR(32)  NOT NULL DEFAULT 'active',   -- TBD-05
    version          BIGINT       NOT NULL DEFAULT 0,
    archived_at      TIMESTAMPTZ,
    archived_reason  VARCHAR(255),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_companies PRIMARY KEY (id),
    CONSTRAINT uk_companies_owner_domain UNIQUE (owner_id, domain)
);

CREATE INDEX idx_companies_owner_created ON companies (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- M1 核心业务表：contacts（docs/DATABASE.md + TBD-28 补列）
-- ---------------------------------------------------------------------
CREATE TABLE contacts (
    id              BIGINT       NOT NULL,
    owner_id        BIGINT       NOT NULL,
    company_id      BIGINT       NOT NULL,
    full_name       VARCHAR(255) NOT NULL,
    first_name      VARCHAR(128),               -- TBD-28
    last_name       VARCHAR(128),               -- TBD-28
    job_title       VARCHAR(255),
    department      VARCHAR(128),
    email           VARCHAR(320),
    email_status    VARCHAR(32),
    phone           VARCHAR(64),
    linkedin_url    VARCHAR(512),
    country         VARCHAR(128),               -- TBD-28
    source_id       BIGINT,
    version         BIGINT       NOT NULL DEFAULT 0,
    archived_at     TIMESTAMPTZ,
    archived_reason VARCHAR(255),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_contacts PRIMARY KEY (id),
    CONSTRAINT fk_contacts_company
        FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT uk_contacts_owner_email UNIQUE (owner_id, email)
);

CREATE INDEX idx_contacts_owner_company ON contacts (owner_id, company_id);
