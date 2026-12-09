-- J09 / API-04.03、API-04.04：事务性 Outbox、消费端 Inbox 去重与作业运行基座。
--
-- 设计依据（api-integration/BACKEND-DEPLOYMENT.md「数据与故障恢复」）：
--   * 创建任务时在同一个 PG 事务里写「作业 + 幂等记录 + Outbox」，不直接写 Kafka：
--     Kafka 不可用时请求仍然成功，恢复后由发布器重投；
--   * 发布器用 FOR UPDATE SKIP LOCKED 在短事务里取得租约，Kafka 确认后按租约标记已发布；
--     确认后崩溃则租约过期重投 —— 语义是 at-least-once，重复由消费端去重兜住；
--   * 消费端按 (consumer_group, event_id) 唯一去重，业务状态与 Inbox 行在同一事务提交，
--     提交之后才确认 offset；不同消息 ID 的同一业务结果再用 business_key 拦截；
--   * 作业以 due_at + 租约驱动，多 Worker 并发抢占；有限重试退避，耗尽进死信并留档。
--
-- 禁止修改已发布的 V1～V5，只允许继续新增 V<n>。

-- ---------------------------------------------------------------------
-- 事务性 Outbox：事件封套的权威副本。
-- 封套字段（event_id / event_type / schema_version / owner_id / aggregate_id / attempt /
-- occurred_at / trace_id / payload）落成列而不是只塞进 payload：发布器从列重建封套，
-- 数据库里看到的就是实际发出去的那一份，不存在「库里一份、线上另一份」的漂移。
-- ---------------------------------------------------------------------
CREATE TABLE outbox_events (
    event_id          UUID         NOT NULL,
    owner_id          BIGINT       NOT NULL,
    aggregate_type    VARCHAR(64)  NOT NULL,
    aggregate_id      BIGINT       NOT NULL,
    event_type        VARCHAR(96)  NOT NULL,
    topic             VARCHAR(128) NOT NULL,
    partition_key     VARCHAR(128) NOT NULL,
    schema_version    INT          NOT NULL,
    attempt           INT          NOT NULL DEFAULT 1,
    trace_id          VARCHAR(64),
    occurred_at       TIMESTAMPTZ  NOT NULL,
    payload           JSONB        NOT NULL,
    status            VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    available_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    publish_attempts  INT          NOT NULL DEFAULT 0,
    lease_owner       VARCHAR(128),
    lease_token       UUID,
    lease_expires_at  TIMESTAMPTZ,
    published_at      TIMESTAMPTZ,
    last_error        VARCHAR(512),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_outbox_events PRIMARY KEY (event_id),
    CONSTRAINT ck_outbox_events_status
        CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED', 'DEAD_LETTER')),
    CONSTRAINT ck_outbox_events_schema_version CHECK (schema_version >= 1),
    CONSTRAINT ck_outbox_events_attempt CHECK (attempt >= 1)
);

-- 派发索引：只覆盖还要发的行，积压查询与抢占都走它。
CREATE INDEX idx_outbox_events_dispatch
    ON outbox_events (available_at, event_id)
    WHERE status IN ('PENDING', 'FAILED');

-- 审计索引：按聚合回溯某个任务发出了哪些事件。
CREATE INDEX idx_outbox_events_aggregate
    ON outbox_events (owner_id, aggregate_type, aggregate_id, occurred_at DESC);

-- 租约回收索引：进程崩溃后按过期时间找回可重投的行。
CREATE INDEX idx_outbox_events_lease
    ON outbox_events (lease_expires_at)
    WHERE status IN ('PENDING', 'FAILED');

-- ---------------------------------------------------------------------
-- 消费端 Inbox：去重与「提交后确认」的证据。
-- 唯一键 (consumer_group, event_id) 让重复投递在同一事务里撞唯一约束，
-- 业务副作用只发生一次；business_key 拦住「同一业务结果换了消息 ID」的重复。
-- ---------------------------------------------------------------------
CREATE TABLE consumer_inbox (
    id             BIGINT       NOT NULL,
    consumer_group VARCHAR(128) NOT NULL,
    event_id       UUID         NOT NULL,
    topic          VARCHAR(128) NOT NULL,
    partition_no   INT,
    offset_no      BIGINT,
    business_key   VARCHAR(160) NOT NULL,
    payload_hash   VARCHAR(64)  NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'PROCESSING',
    attempt        INT          NOT NULL DEFAULT 1,
    received_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at   TIMESTAMPTZ,
    last_error     VARCHAR(512),
    CONSTRAINT pk_consumer_inbox PRIMARY KEY (id),
    CONSTRAINT uk_consumer_inbox_event UNIQUE (consumer_group, event_id),
    CONSTRAINT ck_consumer_inbox_status
        CHECK (status IN ('PROCESSING', 'DONE', 'FAILED', 'DEAD_LETTER'))
);

CREATE INDEX idx_consumer_inbox_business
    ON consumer_inbox (consumer_group, business_key);

-- ---------------------------------------------------------------------
-- 采集作业（docs/DATABASE.md §7 crawl_tasks + J09 运行字段）。
-- 运行字段（attempt / due_at / 租约 / cancel_requested_at / terminal_reason）属于运行基座，
-- 与业务计数字段放在同一张表：抢占、退避和终态判定必须在一个原子更新里完成。
-- ---------------------------------------------------------------------
CREATE TABLE crawl_tasks (
    id                  BIGINT       NOT NULL,
    owner_id            BIGINT       NOT NULL,
    task_name           VARCHAR(255) NOT NULL,
    source_type         VARCHAR(50)  NOT NULL,
    keyword             VARCHAR(500),
    country_code        VARCHAR(10),
    config              JSONB,
    status              VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    attempt             INT          NOT NULL DEFAULT 0,
    max_attempts        INT          NOT NULL DEFAULT 5,
    due_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    lease_owner         VARCHAR(128),
    lease_token         UUID,
    lease_expires_at    TIMESTAMPTZ,
    cancel_requested_at TIMESTAMPTZ,
    terminal_reason     VARCHAR(64),
    last_error          VARCHAR(512),
    total_found         INT          NOT NULL DEFAULT 0,
    imported_count      INT          NOT NULL DEFAULT 0,
    duplicate_count     INT          NOT NULL DEFAULT 0,
    failed_count        INT          NOT NULL DEFAULT 0,
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_crawl_tasks PRIMARY KEY (id),
    CONSTRAINT ck_crawl_tasks_status
        CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'PARTIAL_SUCCESS',
                          'FAILED', 'CANCELLED', 'DEAD_LETTER')),
    CONSTRAINT ck_crawl_tasks_attempt CHECK (attempt >= 0 AND max_attempts >= 1)
);

-- 抢占索引：Worker 每轮只扫「该跑了」的行。
CREATE INDEX idx_crawl_tasks_due
    ON crawl_tasks (due_at, id)
    WHERE status IN ('PENDING', 'RUNNING');

CREATE INDEX idx_crawl_tasks_owner
    ON crawl_tasks (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 死信留档：Outbox 与作业两条链路的终态失败都要可定位（谁、哪次尝试、为什么）。
-- ---------------------------------------------------------------------
CREATE TABLE dead_letter_events (
    id            BIGINT       NOT NULL,
    owner_id      BIGINT,
    source_type   VARCHAR(32)  NOT NULL,
    source_id     VARCHAR(128) NOT NULL,
    event_type    VARCHAR(96),
    topic         VARCHAR(128),
    attempts      INT          NOT NULL,
    reason        VARCHAR(64)  NOT NULL,
    last_error    VARCHAR(512),
    payload       JSONB,
    occurred_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_dead_letter_events PRIMARY KEY (id),
    CONSTRAINT ck_dead_letter_events_source
        CHECK (source_type IN ('OUTBOX', 'JOB', 'INBOX')),
    CONSTRAINT ck_dead_letter_events_attempts CHECK (attempts >= 1)
);

CREATE INDEX idx_dead_letter_events_owner
    ON dead_letter_events (owner_id, occurred_at DESC);
