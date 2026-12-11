-- =====================================================================
-- J16 补充：跟进规则变更历史（/followup-rules 的 meta.history，Vue RulesResponse）。
--
--   * followup_rule_history 规则级审计（创建/更新/禁用/删除），与任务历史分表，
--     规则版本号（followup_rules.version）每次变更 +1 并留痕。
-- =====================================================================

CREATE TABLE followup_rule_history (
    id          BIGINT       NOT NULL,
    owner_id    BIGINT       NOT NULL,
    rule_id     BIGINT       NOT NULL,
    event       VARCHAR(32)  NOT NULL,
    detail      TEXT,
    version     INT          NOT NULL,
    occurred_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_followup_rule_history PRIMARY KEY (id),
    CONSTRAINT ck_followup_rule_history_event
        CHECK (event IN ('created', 'updated', 'disabled', 'deleted'))
);

CREATE INDEX idx_followup_rule_history_owner_rule
    ON followup_rule_history (owner_id, rule_id, occurred_at DESC);
CREATE INDEX idx_followup_rule_history_owner_time
    ON followup_rule_history (owner_id, occurred_at DESC);
