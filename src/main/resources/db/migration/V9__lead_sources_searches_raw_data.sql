-- J11 / API-07.01～07.04、API-18.03：数据源配置、搜索父任务、采集日志与原始记录。
--
-- 设计依据：
--   * docs/DATA-SOURCE.md §2：能力标签（IMPLEMENTED/CONFIGURED/CONNECTED/VERIFIED/
--     NOT_CONFIGURED/BLOCKED）由配置与试连/运行证据推导，不允许把「未接入真实供应商」
--     标成已可用；本轮无真实供应商授权，VERIFIED 不由仿真运行背书。
--   * API-CONTRACT.md §4：搜索 = 父任务记录，一个搜索下每个已启用来源一条采集子任务；
--     零结果是正常结果；取消先置 cancelRequested，Worker 检查点确认后 CANCELLED。
--   * 采集进程不直接写 CRM：原始记录先落 raw_data（带来源平台/来源 URL/外部记录 ID/
--     关键词/采集时间/许可依据），人工或导入动作才把记录推进 companies。
--
-- 禁止修改已发布的 V1～V8，只允许继续新增 V<n>。

-- ---------------------------------------------------------------------
-- 数据源配置（Owner 级）。
--
-- credential_cipher 存「凭据密文」而不是明文：读取接口只回 credential_hint（末 4 位），
-- 写入接口只写不回显（PRD §11 凭据保护口径，与 settings 凭据同一套约束）。
-- capability 不落库：它由 enabled + 配置 + 试连/运行证据推导，落库的是证据
-- （last_test_* / last_run_*），标签在读取时计算——这样「试连一次就永久 CONNECTED」
-- 这类漂移不可能发生。
-- ---------------------------------------------------------------------
CREATE TABLE lead_sources (
    id                BIGINT       NOT NULL,
    owner_id          BIGINT       NOT NULL,
    name              VARCHAR(128) NOT NULL,
    type              VARCHAR(50)  NOT NULL,
    provider          VARCHAR(64),
    license           VARCHAR(255),
    credential_cipher TEXT,
    credential_hint   VARCHAR(16),
    rate_limit        INT,
    scope             JSONB,
    note              VARCHAR(500),
    enabled           BOOLEAN      NOT NULL DEFAULT true,
    last_test_at      TIMESTAMPTZ,
    last_test_result  VARCHAR(16),
    last_test_message VARCHAR(255),
    last_run_at       TIMESTAMPTZ,
    last_run_status   VARCHAR(32),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_lead_sources PRIMARY KEY (id),
    CONSTRAINT uk_lead_sources_owner_name UNIQUE (owner_id, name),
    CONSTRAINT ck_lead_sources_type CHECK (type IS NOT NULL AND type <> ''),
    CONSTRAINT ck_lead_sources_last_test_result
        CHECK (last_test_result IS NULL OR last_test_result IN ('OK', 'FAIL', 'NOT_CONFIGURED')),
    CONSTRAINT ck_lead_sources_rate_limit CHECK (rate_limit IS NULL OR rate_limit >= 0)
);

CREATE INDEX idx_lead_sources_owner ON lead_sources (owner_id, enabled, name);

-- ---------------------------------------------------------------------
-- 搜索父任务（API-CONTRACT §4：一个搜索记录下每个已启用来源独立任务）。
-- sources 存来源 ID 数组（crawl_tasks.source_type 之外的执行引用），
-- filters 存 websiteRequired/emailRequired（email 缺失是来源事实，不猜测）。
-- ---------------------------------------------------------------------
CREATE TABLE searches (
    id               BIGINT       NOT NULL,
    owner_id         BIGINT       NOT NULL,
    keyword          VARCHAR(500) NOT NULL,
    country_code     VARCHAR(10),
    region           VARCHAR(128),
    industry         VARCHAR(128),
    product          VARCHAR(255),
    company_type     VARCHAR(64),
    result_limit     INT          NOT NULL DEFAULT 25,
    filters          JSONB,
    sources          JSONB,
    status           VARCHAR(32)  NOT NULL DEFAULT 'RUNNING',
    result_count     INT          NOT NULL DEFAULT 0,
    idempotency_key  VARCHAR(128),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_searches PRIMARY KEY (id),
    CONSTRAINT ck_searches_status
        CHECK (status IN ('RUNNING', 'COMPLETED', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_searches_result_limit CHECK (result_limit BETWEEN 1 AND 100),
    -- 幂等键在 Owner 范围内唯一：同键重放直接命中已有搜索，不产生第二条搜索。
    CONSTRAINT uk_searches_owner_idem UNIQUE (owner_id, idempotency_key)
);

CREATE INDEX idx_searches_owner_created ON searches (owner_id, created_at DESC);

-- 搜索 → 采集子任务的外键（crawl_tasks.search_id 在下方补列后建）。
-- 放在 raw_data 之前：crawl_task_logs / raw_data 都以 task_id 为锚。

-- ---------------------------------------------------------------------
-- 采集任务日志（脱敏：只写状态与计数，不写凭据/请求头）。
-- attempt 列让日志抽屉能按「第几次尝试」分组（前端 CrawlLogsResponse.attempts）。
-- ---------------------------------------------------------------------
CREATE TABLE crawl_task_logs (
    id         BIGINT       NOT NULL,
    task_id    BIGINT       NOT NULL,
    attempt    INT          NOT NULL,
    logged_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    level      VARCHAR(8)   NOT NULL,
    message    VARCHAR(512) NOT NULL,
    CONSTRAINT pk_crawl_task_logs PRIMARY KEY (id),
    CONSTRAINT ck_crawl_task_logs_level CHECK (level IN ('INFO', 'WARN', 'ERROR')),
    CONSTRAINT ck_crawl_task_logs_attempt CHECK (attempt >= 1)
);

CREATE INDEX idx_crawl_task_logs_task ON crawl_task_logs (task_id, logged_at);

-- crawl_tasks 补 search_id：原始记录与搜索结果的关联锚点（J09 建表时搜索尚未落表）。
ALTER TABLE crawl_tasks ADD COLUMN search_id BIGINT;

-- 采集子任务 → 搜索父任务。
ALTER TABLE crawl_tasks
    ADD CONSTRAINT fk_crawl_tasks_search
        FOREIGN KEY (search_id) REFERENCES searches (id) ON DELETE CASCADE;

CREATE INDEX idx_crawl_tasks_search ON crawl_tasks (search_id, id);

-- ---------------------------------------------------------------------
-- 原始记录（采集结果的权威副本，Java 统一入库）。
--
-- 唯一键 (task_id, provider_record_id)：同一条外部记录重复投递只保留一份，
-- 与 crawl_task_results 的 (task_id, attempt) 回执幂等同一口径。
-- provider_record_id 为 null（上游没给外部 ID）时退化为按 payload 全文去重由
-- 调用方负责——采集器必须尽量提供稳定外部 ID，这是 DATA-SOURCE.md 的输入要求。
--
-- processing_status 取值与 front-vue 的 ProcessingStatus 冻结一致（RAW/NORMALIZED/
-- FAILED/IN_REVIEW/IMPORTED/LINKED/REJECTED）：原始记录默认 RAW，导入推进到
-- IMPORTED/LINKED/IN_REVIEW，人工拒绝为 REJECTED。
-- ---------------------------------------------------------------------
CREATE TABLE raw_data (
    id                BIGINT       NOT NULL,
    owner_id          BIGINT       NOT NULL,
    task_id           BIGINT       NOT NULL,
    search_id         BIGINT,
    result_id         BIGINT,
    provider          VARCHAR(64),
    source_type       VARCHAR(50),
    source_url        VARCHAR(1000),
    provider_record_id VARCHAR(128),
    keyword           VARCHAR(500),
    country_code      VARCHAR(10),
    collected_at      TIMESTAMPTZ,
    license_basis     VARCHAR(255),
    idempotency_key   VARCHAR(128),
    processing_status VARCHAR(16)  NOT NULL DEFAULT 'RAW',
    company_id        BIGINT,
    payload           JSONB        NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_raw_data PRIMARY KEY (id),
    CONSTRAINT uk_raw_data_task_record UNIQUE (task_id, provider_record_id),
    CONSTRAINT ck_raw_data_status
        CHECK (processing_status IN ('RAW', 'NORMALIZED', 'FAILED', 'IN_REVIEW', 'IMPORTED', 'LINKED', 'REJECTED')),
    CONSTRAINT fk_raw_data_task
        FOREIGN KEY (task_id) REFERENCES crawl_tasks (id) ON DELETE CASCADE,
    CONSTRAINT fk_raw_data_search
        FOREIGN KEY (search_id) REFERENCES searches (id) ON DELETE CASCADE
);

CREATE INDEX idx_raw_data_task ON raw_data (task_id, id);
CREATE INDEX idx_raw_data_search ON raw_data (search_id, id);
CREATE INDEX idx_raw_data_owner ON raw_data (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 导入批次（POST /imports 的落点：批次是「一批原始记录推进 CRM」的账本）。
-- 单条导入（POST /raw-data/{rawId}/import）不建批次；批次的 total 是受理时的
-- 计划数，imported 计数由单条导入累计回写。
-- ---------------------------------------------------------------------
CREATE TABLE import_batches (
    id         BIGINT       NOT NULL,
    owner_id   BIGINT       NOT NULL,
    type       VARCHAR(32)  NOT NULL,
    label      VARCHAR(255),
    total      INT          NOT NULL DEFAULT 0,
    imported   INT          NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_import_batches PRIMARY KEY (id),
    CONSTRAINT ck_import_batches_type CHECK (type IN ('RAW', 'CSV', 'EXCEL'))
);

CREATE INDEX idx_import_batches_owner ON import_batches (owner_id, created_at DESC);
