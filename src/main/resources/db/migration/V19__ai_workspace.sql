-- J21 / API-15：AI 工作台（运行台账、分析/评分结果、邮件草稿）。
--
-- 三张表各自承担一件事，避免「一张万能表」把历史、结果和草稿混在一起：
--   * ai_runs     每次调用供应商的**台账**：请求 ID、状态、外发字段、耗时、失败键。
--                 SECURITY.md §9 要求「版本化提示词、模型配置、来源引用、置信度和历史」，
--                 并把「供应商失败」表达成错误状态而不是假成功——失败行留在这里。
--   * ai_analyses 分析/评分结果（公司分析、线索评分共用 schema）。
--   * ai_drafts   邮件草稿；草稿只是建议，发信仍走 J13/J15 的预览+人工审批链路。
--
-- 空值语义：供应商没给出的评分因子是 NULL，不是 0；未知权重不计入总分（Q-24）。

CREATE SEQUENCE ai_run_ref_seq START 1;
CREATE SEQUENCE ai_analysis_ref_seq START 1;
CREATE SEQUENCE ai_draft_ref_seq START 1;

CREATE TABLE ai_runs (
    id             BIGINT       NOT NULL,
    run_ref        VARCHAR(16)  NOT NULL,
    owner_id       BIGINT       NOT NULL,
    request_id     VARCHAR(64),
    type           VARCHAR(32)  NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    company_id     BIGINT,
    company_name   VARCHAR(255),
    model          VARCHAR(128),
    prompt_version VARCHAR(64),
    shared_fields  JSONB        NOT NULL DEFAULT '[]'::jsonb,
    result_summary TEXT,
    result_payload JSONB,
    error_key      VARCHAR(64),
    error_message  TEXT,
    started_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at    TIMESTAMPTZ,
    duration_ms    BIGINT,
    CONSTRAINT pk_ai_runs PRIMARY KEY (id),
    CONSTRAINT uk_ai_runs_ref UNIQUE (run_ref),
    CONSTRAINT ck_ai_runs_type
        CHECK (type IN ('COMPANY_ANALYSIS', 'LEAD_SCORE', 'EMAIL_GENERATION', 'REPLY_ANALYSIS')),
    CONSTRAINT ck_ai_runs_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED'))
);

-- 每日额度按 Owner + 开始时间计数（Q-24 额度上限）；类型/公司筛选走同一索引前缀。
CREATE INDEX idx_ai_runs_owner_started ON ai_runs (owner_id, started_at DESC);
CREATE INDEX idx_ai_runs_owner_type ON ai_runs (owner_id, type, started_at DESC);
CREATE INDEX idx_ai_runs_owner_company ON ai_runs (owner_id, company_id, started_at DESC);

CREATE TABLE ai_analyses (
    id              BIGINT      NOT NULL,
    analysis_ref    VARCHAR(16) NOT NULL,
    owner_id        BIGINT      NOT NULL,
    company_id      BIGINT      NOT NULL,
    type            VARCHAR(32) NOT NULL,
    result          JSONB       NOT NULL,
    score           JSONB       NOT NULL,
    confidence      VARCHAR(16) NOT NULL,
    suggested_grade CHAR(1),
    inputs          JSONB       NOT NULL DEFAULT '{}'::jsonb,
    model           VARCHAR(128),
    prompt_version  VARCHAR(64),
    run_id          BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_analyses PRIMARY KEY (id),
    CONSTRAINT uk_ai_analyses_ref UNIQUE (analysis_ref),
    CONSTRAINT ck_ai_analyses_type CHECK (type IN ('COMPANY_ANALYSIS', 'LEAD_SCORE')),
    CONSTRAINT ck_ai_analyses_confidence CHECK (confidence IN ('High', 'Medium', 'Low')),
    CONSTRAINT ck_ai_analyses_grade
        CHECK (suggested_grade IS NULL OR suggested_grade IN ('A', 'B', 'C', 'D')),
    CONSTRAINT fk_ai_analyses_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_ai_analyses_run FOREIGN KEY (run_id) REFERENCES ai_runs (id)
);

-- 公司详情/工作台历史：按公司取最近 N 次（type 可选过滤）。
CREATE INDEX idx_ai_analyses_company ON ai_analyses (owner_id, company_id, created_at DESC);

CREATE TABLE ai_drafts (
    id                   BIGINT      NOT NULL,
    draft_ref            VARCHAR(16) NOT NULL,
    owner_id             BIGINT      NOT NULL,
    company_id           BIGINT      NOT NULL,
    contact_id           BIGINT,
    email_type           VARCHAR(64) NOT NULL,
    tone                 VARCHAR(32) NOT NULL,
    subject              TEXT        NOT NULL,
    body                 TEXT        NOT NULL,
    chinese_explanation  TEXT        NOT NULL,
    evidence             JSONB       NOT NULL DEFAULT '[]'::jsonb,
    warnings             JSONB       NOT NULL DEFAULT '[]'::jsonb,
    model                VARCHAR(128),
    run_id               BIGINT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_drafts PRIMARY KEY (id),
    CONSTRAINT uk_ai_drafts_ref UNIQUE (draft_ref),
    CONSTRAINT fk_ai_drafts_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_ai_drafts_run FOREIGN KEY (run_id) REFERENCES ai_runs (id)
);

CREATE INDEX idx_ai_drafts_owner_company ON ai_drafts (owner_id, company_id, created_at DESC);
