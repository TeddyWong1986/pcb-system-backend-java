-- =====================================================================
-- J16 跟进规则、任务与活动历史（EMAIL-FLOW §11/§12；API-CONTRACT 跟进章节）
--
--   * followup_rules     跟进计划步骤（版本化：version 乐观锁；order 步骤序；
--                        delay_days 相对首封出站邮件的间隔；kind EMAIL/CALL/TASK）
--   * followup_tasks     跟进任务（state 存 open/completed/cancelled/paused；
--                        DUE/OVERDUE/UPCOMING 是读取时按 Owner 时区从 due_at 派生的展示态）
--   * followup_task_history 任务活动历史（审计：谁在何时做了什么；auto_stopped 由停止矩阵写入）
--
--   * 下一步去重：同一 (owner, rule) 至多一个 open/paused 任务的部分唯一索引，
--     完成任务后生成下一步用 INSERT ... ON CONFLICT DO NOTHING，
--     并发/重复完成只落一个下一任务（Q-22 / F7 幂等）。
-- =====================================================================

CREATE TABLE followup_rules (
    id          BIGINT       NOT NULL,
    owner_id    BIGINT       NOT NULL,
    name        VARCHAR(128) NOT NULL,
    order_no    INT          NOT NULL,
    delay_days  INT          NOT NULL,
    kind        VARCHAR(16)  NOT NULL,
    template_id BIGINT,
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    version     INT          NOT NULL DEFAULT 1,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_followup_rules PRIMARY KEY (id),
    CONSTRAINT uk_followup_rules_owner_name UNIQUE (owner_id, name),
    CONSTRAINT ck_followup_rules_kind CHECK (kind IN ('EMAIL', 'CALL', 'TASK')),
    CONSTRAINT ck_followup_rules_delay CHECK (delay_days >= 0 AND delay_days <= 365),
    CONSTRAINT ck_followup_rules_order CHECK (order_no >= 0)
);

CREATE INDEX idx_followup_rules_owner_order ON followup_rules (owner_id, order_no);

CREATE TABLE followup_tasks (
    id           BIGINT       NOT NULL,
    owner_id     BIGINT       NOT NULL,
    company_id   BIGINT       NOT NULL,
    contact_id   BIGINT,
    kind         VARCHAR(16)  NOT NULL,
    rule_id      BIGINT,
    state        VARCHAR(16)  NOT NULL DEFAULT 'open',
    due_at       TIMESTAMPTZ  NOT NULL,
    completed_at TIMESTAMPTZ,
    outcome      VARCHAR(32),
    note         TEXT,
    stop_reason  VARCHAR(64),
    stopped_at   TIMESTAMPTZ,
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_followup_tasks PRIMARY KEY (id),
    CONSTRAINT ck_followup_tasks_kind CHECK (kind IN ('EMAIL', 'CALL', 'TASK')),
    CONSTRAINT ck_followup_tasks_state CHECK (state IN ('open', 'completed', 'cancelled', 'paused')),
    CONSTRAINT ck_followup_tasks_outcome
        CHECK (outcome IS NULL OR outcome IN ('EMAIL_SENT', 'CALLED', 'HANDLED_OUTSIDE', 'OTHER'))
);

CREATE INDEX idx_followup_tasks_owner_due ON followup_tasks (owner_id, due_at);
CREATE INDEX idx_followup_tasks_owner_state ON followup_tasks (owner_id, state);
CREATE INDEX idx_followup_tasks_owner_company ON followup_tasks (owner_id, company_id);

-- 下一步去重（Q-22/F7）：同一规则至多一个未终结任务，重复/并发完成只生成一个下一任务。
CREATE UNIQUE INDEX uk_followup_open_rule
    ON followup_tasks (owner_id, rule_id)
    WHERE state IN ('open', 'paused') AND rule_id IS NOT NULL;

CREATE TABLE followup_task_history (
    id          BIGINT       NOT NULL,
    owner_id    BIGINT       NOT NULL,
    task_id     BIGINT       NOT NULL,
    action      VARCHAR(32)  NOT NULL,
    actor_id    BIGINT,
    actor_label VARCHAR(128),
    request_id  VARCHAR(64),
    before_data JSONB,
    after_data  JSONB,
    occurred_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_followup_task_history PRIMARY KEY (id),
    CONSTRAINT ck_followup_task_history_action
        CHECK (action IN ('created', 'rescheduled', 'paused', 'resumed',
                          'completed', 'cancelled', 'auto_stopped'))
);

CREATE INDEX idx_followup_history_owner_task ON followup_task_history (owner_id, task_id, occurred_at DESC);
CREATE INDEX idx_followup_history_owner_time ON followup_task_history (owner_id, occurred_at DESC);
