-- =====================================================================
-- J22 / API-16.01～16.04：商机、RFQ 与报价（PRD Sales；API-CONTRACT §3 Sales）
--
--   * opportunities  商机：11 个阶段、估值可空（未知=不估价，绝不按 0 计）、
--                    version 乐观锁；归属 owner_id + 公司 FK。
--   * rfqs           询价：来源邮件 source_email_id 在同一 Owner 内唯一 ——
--                    同一封入站邮件只能建一张 RFQ（重复建返回 409 STATE_CONFLICT）。
--   * quotations     报价：单价 × 数量 = 总额（只做台账，不套 PCB 成本公式，PRD P2）；
--                    EXPIRED 由 valid_until 在读取时派生，不落库（TBD-18）。
--   * quotation_versions 报价不可变快照账本：每次创建/编辑写入一行，
--                    历史可追溯（报价「版本」与「历史」由此重建）。
--   * sales_events   商机/RFQ/报价的时间线事件（归属、阶段、发送、赢单）。
--
-- 金额口径：NUMERIC(18,2)/NUMERIC(18,4)；不同币种永不合并，汇总一律 GROUP BY currency。
-- 禁止修改已发布的 V1～V19，只允许继续新增 V<n>。
-- =====================================================================

-- 业务编号（对外 ID）由数据库序列生成，应用层不查 MAX；并发下不会重号。
CREATE SEQUENCE seq_sales_opportunity_code;
CREATE SEQUENCE seq_sales_rfq_code;
CREATE SEQUENCE seq_sales_quotation_code;

-- ---------------------------------------------------------------------
-- 商机
-- ---------------------------------------------------------------------
CREATE TABLE opportunities (
    id                  BIGINT       NOT NULL,
    owner_id            BIGINT       NOT NULL,
    code                VARCHAR(32)  NOT NULL,
    company_id          BIGINT       NOT NULL,
    contact_id          BIGINT,
    name                VARCHAR(150) NOT NULL,
    value               NUMERIC(18,2),
    currency            CHAR(3)      NOT NULL DEFAULT 'USD',
    stage               VARCHAR(24)  NOT NULL DEFAULT 'NEW_LEAD',
    expected_close_date DATE,
    closed_at           TIMESTAMPTZ,
    lost_reason         VARCHAR(255),
    version             BIGINT       NOT NULL DEFAULT 1,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_opportunities PRIMARY KEY (id),
    CONSTRAINT uk_opportunities_owner_code UNIQUE (owner_id, code),
    CONSTRAINT fk_opportunities_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_opportunities_contact FOREIGN KEY (contact_id) REFERENCES contacts (id),
    CONSTRAINT ck_opportunities_stage CHECK (stage IN (
        'NEW_LEAD', 'CONTACTED', 'REPLIED', 'QUALIFIED', 'RFQ_RECEIVED', 'QUOTATION_SENT',
        'SAMPLE_REQUESTED', 'SAMPLE_SENT', 'NEGOTIATION', 'WON', 'LOST')),
    CONSTRAINT ck_opportunities_currency CHECK (currency IN ('USD', 'EUR', 'GBP', 'CNY', 'JPY')),
    CONSTRAINT ck_opportunities_value CHECK (value IS NULL OR value >= 0)
);

CREATE INDEX idx_opportunities_owner_stage ON opportunities (owner_id, stage);
CREATE INDEX idx_opportunities_owner_company ON opportunities (owner_id, company_id);
CREATE INDEX idx_opportunities_owner_updated ON opportunities (owner_id, updated_at DESC);

-- ---------------------------------------------------------------------
-- RFQ（询价）
-- ---------------------------------------------------------------------
CREATE TABLE rfqs (
    id              BIGINT       NOT NULL,
    owner_id        BIGINT       NOT NULL,
    code            VARCHAR(32)  NOT NULL,
    company_id      BIGINT       NOT NULL,
    contact_id      BIGINT,
    opportunity_id  BIGINT,
    product         VARCHAR(16)  NOT NULL DEFAULT 'PCB',
    spec            JSONB        NOT NULL DEFAULT CAST('{}' AS JSONB),
    quantity        INT          NOT NULL DEFAULT 1,
    delivery_date   DATE,
    status          VARCHAR(16)  NOT NULL DEFAULT 'NEW',
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    source_email_id BIGINT,
    note            VARCHAR(500),
    version         BIGINT       NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_rfqs PRIMARY KEY (id),
    CONSTRAINT uk_rfqs_owner_code UNIQUE (owner_id, code),
    CONSTRAINT fk_rfqs_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_rfqs_contact FOREIGN KEY (contact_id) REFERENCES contacts (id),
    CONSTRAINT fk_rfqs_opportunity FOREIGN KEY (opportunity_id) REFERENCES opportunities (id),
    CONSTRAINT ck_rfqs_product CHECK (product IN ('PCB', 'PCBA', 'PCB + PCBA')),
    CONSTRAINT ck_rfqs_status CHECK (status IN ('NEW', 'REVIEWING', 'QUOTED', 'WON', 'LOST', 'CANCELLED')),
    CONSTRAINT ck_rfqs_quantity CHECK (quantity BETWEEN 1 AND 10000000)
);

CREATE INDEX idx_rfqs_owner_status ON rfqs (owner_id, status);
CREATE INDEX idx_rfqs_owner_company ON rfqs (owner_id, company_id);
CREATE INDEX idx_rfqs_owner_received ON rfqs (owner_id, received_at DESC);
-- 同一封入站邮件只能建一张 RFQ（API-16.02 / Q-25「同邮件重复建 RFQ」）。
CREATE UNIQUE INDEX uk_rfqs_owner_source_email
    ON rfqs (owner_id, source_email_id)
    WHERE source_email_id IS NOT NULL;

-- ---------------------------------------------------------------------
-- 报价
-- ---------------------------------------------------------------------
CREATE TABLE quotations (
    id             BIGINT        NOT NULL,
    owner_id       BIGINT        NOT NULL,
    code           VARCHAR(32)   NOT NULL,
    rfq_id         BIGINT,
    company_id     BIGINT        NOT NULL,
    opportunity_id BIGINT,
    product        VARCHAR(150)  NOT NULL,
    quantity       INT           NOT NULL,
    unit_price     NUMERIC(18,4) NOT NULL,
    currency       CHAR(3)       NOT NULL DEFAULT 'USD',
    total_amount   NUMERIC(18,2) NOT NULL,
    valid_until    DATE          NOT NULL,
    status         VARCHAR(16)   NOT NULL DEFAULT 'DRAFT',
    sent_at        TIMESTAMPTZ,
    job_id         BIGINT,
    note           VARCHAR(500),
    version        BIGINT        NOT NULL DEFAULT 1,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_quotations PRIMARY KEY (id),
    CONSTRAINT uk_quotations_owner_code UNIQUE (owner_id, code),
    CONSTRAINT fk_quotations_rfq FOREIGN KEY (rfq_id) REFERENCES rfqs (id),
    CONSTRAINT fk_quotations_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_quotations_opportunity FOREIGN KEY (opportunity_id) REFERENCES opportunities (id),
    CONSTRAINT fk_quotations_job FOREIGN KEY (job_id) REFERENCES email_send_jobs (id),
    CONSTRAINT ck_quotations_status
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED')),
    CONSTRAINT ck_quotations_currency CHECK (currency IN ('USD', 'EUR', 'GBP', 'CNY', 'JPY')),
    CONSTRAINT ck_quotations_quantity CHECK (quantity BETWEEN 1 AND 10000000),
    CONSTRAINT ck_quotations_unit_price CHECK (unit_price >= 0)
);

CREATE INDEX idx_quotations_owner_status ON quotations (owner_id, status);
CREATE INDEX idx_quotations_owner_rfq ON quotations (owner_id, rfq_id);
CREATE INDEX idx_quotations_owner_opportunity ON quotations (owner_id, opportunity_id);
CREATE INDEX idx_quotations_owner_created ON quotations (owner_id, created_at DESC);

-- 报价不可变快照：创建/编辑各写一行，历史与「版本冲突」证据都从这里取。
CREATE TABLE quotation_versions (
    id           BIGINT        NOT NULL,
    owner_id     BIGINT        NOT NULL,
    quotation_id BIGINT        NOT NULL,
    version      INT           NOT NULL,
    status       VARCHAR(16)   NOT NULL,
    total_amount NUMERIC(18,2) NOT NULL,
    snapshot     JSONB         NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_quotation_versions PRIMARY KEY (id),
    CONSTRAINT uk_quotation_versions UNIQUE (quotation_id, version),
    CONSTRAINT fk_quotation_versions_quotation
        FOREIGN KEY (quotation_id) REFERENCES quotations (id)
);

CREATE INDEX idx_quotation_versions_owner
    ON quotation_versions (owner_id, quotation_id, version DESC);

-- ---------------------------------------------------------------------
-- 销售事件（商机 / RFQ / 报价时间线）
-- ---------------------------------------------------------------------
CREATE TABLE sales_events (
    id          BIGINT      NOT NULL,
    owner_id    BIGINT      NOT NULL,
    entity_type VARCHAR(16) NOT NULL,
    entity_id   BIGINT      NOT NULL,
    event       VARCHAR(64) NOT NULL,
    detail      TEXT,
    actor       VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_sales_events PRIMARY KEY (id),
    CONSTRAINT ck_sales_events_entity CHECK (entity_type IN ('opportunity', 'rfq', 'quotation'))
);

CREATE INDEX idx_sales_events_owner_entity
    ON sales_events (owner_id, entity_type, entity_id, occurred_at DESC, id DESC);

-- ---------------------------------------------------------------------
-- 收件箱补充列（J22 从 Inbox 建 RFQ 所需的最小字段）
--
-- IMAP 同步与人工关联仍由 J14（API-12）交付；本迁移只补 J22 需要的
-- 「来源、公司/联系人归属、正文、已处理」四类可空列，不改变已有行。
-- ---------------------------------------------------------------------
ALTER TABLE email_inbox_messages
    ADD COLUMN direction    VARCHAR(16) NOT NULL DEFAULT 'INBOUND',
    ADD COLUMN company_id   BIGINT,
    ADD COLUMN contact_id   BIGINT,
    ADD COLUMN body         TEXT,
    ADD COLUMN handled_at   TIMESTAMPTZ,
    ADD COLUMN handled_note VARCHAR(255),
    ADD CONSTRAINT ck_email_inbox_messages_direction
        CHECK (direction IN ('INBOUND', 'OUTBOUND'));

CREATE INDEX idx_email_inbox_messages_owner_company
    ON email_inbox_messages (owner_id, company_id, received_at DESC);
