-- J20 / API-09：海关交易记录表。
--
-- 为什么独立一张表而不是塞进 companies 或 raw_data：
--   * trade_records 是「供应商原始交易行」的结构化投影，与 raw_data（自由 JSONB 原始载荷）不同：
--     前者有固定列（HS、日期、数量、币种、来源），后端需要按列筛选/聚合/导出。
--   * companies 是企业主档，交易记录是「某企业某时买了什么」的证据行，语义不同，混存会
--     让公司详情页的交易 Tab 去扫一张带自由 JSONB 的宽表。
--   * import_batches / import_batch_rows 已有批次账本（J12），trade_records 只存行本身。
--
-- 空值语义（DATA-SOURCE §5、M1-CONTRACT-FREEZE §4.3）：
--   * quantity / weight / value / currency 为 NULL 表示「供应商未提供该字段」——
--     绝不以 0 冒充未知（Q-15：海关对账金额/币种/单位/未知值）。
--   * company_id 可空：企业关联不只看名字，歧义保留未匹配（DATA-SOURCE §5）。
--   * source_record_id 可空：供应商未给 ID 时为 NULL，去重退化为 importer+HS+日期。
--
-- 去重（Q-15 并发去重）：
--   * 有 source_record_id 的供应商记录按 (owner_id, source_record_id) 唯一——
--     两个并发导入同一供应商记录不会创建重复行（DB 级唯一索引）。
--   * 无 source_record_id 的 CSV 行由预检 warn「无来源 ID，重复风险由导入者承担」，
--     不加唯一约束（同一企业同一天同一 HS 的多笔合法交易不应被拒绝）。

CREATE TABLE trade_records (
    id                  BIGINT       NOT NULL,
    owner_id            BIGINT       NOT NULL,
    importer            VARCHAR(255) NOT NULL,
    importer_domain     VARCHAR(255),
    exporter            VARCHAR(255),
    hs_code             VARCHAR(32)  NOT NULL,
    hs_version          VARCHAR(32)  NOT NULL DEFAULT 'HS2022',
    description         TEXT,
    pcb_relevance       VARCHAR(16)  NOT NULL,
    shipment_date       DATE         NOT NULL,
    quantity            NUMERIC(18,4),
    quantity_unit       VARCHAR(32),
    weight              NUMERIC(18,4),
    weight_unit         VARCHAR(32),
    value               NUMERIC(18,4),
    currency            CHAR(3),
    origin_country      VARCHAR(64),
    destination_country VARCHAR(64),
    provider            VARCHAR(64)  NOT NULL,
    source_record_id    VARCHAR(128),
    company_id          BIGINT,
    linked_by           VARCHAR(16),
    linked_at           TIMESTAMPTZ,
    imported_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    import_id           BIGINT,
    CONSTRAINT pk_trade_records PRIMARY KEY (id),
    CONSTRAINT ck_trade_records_pcb_relevance
        CHECK (pcb_relevance IN ('PCB_HS', 'VERIFY', 'NOT_PCB')),
    CONSTRAINT ck_trade_records_linked_by
        CHECK (linked_by IS NULL OR linked_by IN ('IMPORTER_DOMAIN', 'MANUAL')),
    CONSTRAINT ck_trade_records_currency
        CHECK (currency IS NULL OR currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_trade_records_value CHECK (value IS NULL OR value >= 0),
    CONSTRAINT ck_trade_records_quantity CHECK (quantity IS NULL OR quantity >= 0),
    CONSTRAINT ck_trade_records_weight CHECK (weight IS NULL OR weight >= 0),
    CONSTRAINT fk_trade_records_company
        FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_trade_records_import
        FOREIGN KEY (import_id) REFERENCES import_batches (id)
);

-- 供应商记录去重：同一 Owner 同一来源 ID 只能有一行（并发导入安全）。
CREATE UNIQUE INDEX uk_trade_records_source
    ON trade_records (owner_id, source_record_id)
    WHERE source_record_id IS NOT NULL;

-- 列表筛选：按 HS、日期、关联状态、币种、供应商。
CREATE INDEX idx_trade_records_owner_date
    ON trade_records (owner_id, shipment_date DESC);
CREATE INDEX idx_trade_records_owner_hs
    ON trade_records (owner_id, hs_code);
CREATE INDEX idx_trade_records_owner_provider
    ON trade_records (owner_id, provider);
CREATE INDEX idx_trade_records_owner_company
    ON trade_records (owner_id, company_id);
CREATE INDEX idx_trade_records_owner_linked
    ON trade_records (owner_id, linked_by);

-- 公司交易 Tab：按 company_id 查该公司的全部交易记录（owner 限定）。
CREATE INDEX idx_trade_records_company
    ON trade_records (company_id, shipment_date DESC);

-- 幂等键落库：import_batches 加 idempotency_key 列（J20）。
-- 为什么 ALTER 而不是新表：批次账本已存在（J12），交易导入复用同一账本，
-- 幂等重放判定需要按 (owner_id, idempotency_key) 找回首次批次。
ALTER TABLE import_batches
    ADD COLUMN idempotency_key VARCHAR(128);

-- 幂等键唯一（同键同批次；并发导入同键时唯一索引保证只有一个批次落库）。
CREATE UNIQUE INDEX uk_import_batches_idempotency
    ON import_batches (owner_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

