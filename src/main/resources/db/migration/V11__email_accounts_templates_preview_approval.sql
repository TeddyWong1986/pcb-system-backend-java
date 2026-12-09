-- J13 / API-10.01～10.03：邮箱账号、模板版本账本、预览指纹、审批快照、发送作业与预检数据。
--
-- 设计依据（docs/EMAIL-FLOW.md + api-integration/API-CONTRACT.md「邮件」）：
--   * 邮箱账号不存任何密码：SMTP/IMAP 口令只进 credential_vault（scope smtp/imap，
--     reference_key account:{id}），本表只存非密配置与逐协议诊断状态；
--   * 模板版本不可变：正文/主题变更追加 email_template_versions 新行，email_templates.version
--     指当前版本；预览与审批快照绑定 template_id + template_version，模板改版即失效；
--   * email_previews.expires_at 到期即「废弃审批」；email_approvals 是不可变快照
--     （审批人 + 完整载荷 + 指纹），发送作业引用它，worker 按指纹重核；
--   * email_send_jobs.idempotency_key 唯一（owner 维度），重试同键返回同一作业；
--   * email_suppressions / email_inbox_messages：预检的退订/退信/未处理回复检查读这两张表；
--     J14 负责同步写入与人工关联接口，本任务只读。
--
-- 禁止修改已发布的 V1～V10，只允许继续新增 V<n>。

-- ---------------------------------------------------------------------
-- 邮箱账号（API-10.01）
-- ---------------------------------------------------------------------
CREATE TABLE email_accounts (
    id            BIGINT       NOT NULL,
    owner_id      BIGINT       NOT NULL,
    account_name  VARCHAR(120) NOT NULL,
    email_address VARCHAR(320) NOT NULL,
    sender_name   VARCHAR(120),
    auth_type     VARCHAR(32)  NOT NULL DEFAULT 'App password',
    smtp_host     VARCHAR(255) NOT NULL,
    smtp_port     INT          NOT NULL DEFAULT 587,
    smtp_security VARCHAR(16)  NOT NULL DEFAULT 'STARTTLS',
    smtp_username VARCHAR(320),
    imap_host     VARCHAR(255),
    imap_port     INT,
    imap_security VARCHAR(16),
    imap_username VARCHAR(320),
    daily_limit   INT          NOT NULL DEFAULT 50,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    sent_today    INT          NOT NULL DEFAULT 0,
    queued        INT          NOT NULL DEFAULT 0,
    smtp_status   VARCHAR(32)  NOT NULL DEFAULT 'NOT_TESTED',
    imap_status   VARCHAR(32)  NOT NULL DEFAULT 'NOT_TESTED',
    smtp_message  VARCHAR(512),
    imap_message  VARCHAR(512),
    last_test_at  TIMESTAMPTZ,
    last_sync_at  TIMESTAMPTZ,
    checkpoint    JSONB,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_accounts PRIMARY KEY (id),
    CONSTRAINT uk_email_accounts_owner_name UNIQUE (owner_id, account_name),
    CONSTRAINT ck_email_accounts_smtp_port CHECK (smtp_port BETWEEN 1 AND 65535),
    CONSTRAINT ck_email_accounts_imap_port CHECK (imap_port IS NULL OR imap_port BETWEEN 1 AND 65535),
    CONSTRAINT ck_email_accounts_daily_limit CHECK (daily_limit BETWEEN 1 AND 2000),
    CONSTRAINT ck_email_accounts_smtp_security CHECK (smtp_security IN ('SSL/TLS', 'STARTTLS')),
    CONSTRAINT ck_email_accounts_imap_security CHECK (imap_security IS NULL OR imap_security IN ('SSL/TLS', 'STARTTLS')),
    -- CHG-03（M1-CONTRACT-FREEZE §9）：新增 FAILED 作为通用连接失败态。Q-17 要求
    -- 连接/认证/TLS 错误分别可诊断：网络不可达既非认证问题也非 TLS 问题，
    -- 复用 TLS_ERROR 会误导排障；Vue ConnectionTestStatus 同步扩展。
    CONSTRAINT ck_email_accounts_smtp_status CHECK (smtp_status IN ('NOT_TESTED', 'CONNECTED', 'AUTH_FAILED', 'TLS_ERROR', 'FAILED')),
    CONSTRAINT ck_email_accounts_imap_status CHECK (imap_status IN ('NOT_TESTED', 'CONNECTED', 'AUTH_FAILED', 'TLS_ERROR', 'FAILED'))
);

CREATE INDEX idx_email_accounts_owner ON email_accounts (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 邮件模板 + 不可变版本账本（API-10.02）
-- ---------------------------------------------------------------------
CREATE TABLE email_templates (
    id           BIGINT       NOT NULL,
    owner_id     BIGINT       NOT NULL,
    template_name VARCHAR(120) NOT NULL,
    category     VARCHAR(64)  NOT NULL DEFAULT 'First Outreach',
    language     VARCHAR(16)  NOT NULL DEFAULT 'zh-CN',
    subject      TEXT         NOT NULL,
    body         TEXT         NOT NULL,
    enabled      BOOLEAN      NOT NULL DEFAULT TRUE,
    usage_count  INT          NOT NULL DEFAULT 0,
    version      INT          NOT NULL DEFAULT 1,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_templates PRIMARY KEY (id),
    CONSTRAINT uk_email_templates_owner_name UNIQUE (owner_id, template_name),
    CONSTRAINT ck_email_templates_version CHECK (version >= 1),
    CONSTRAINT ck_email_templates_category CHECK (category IN (
        'First Outreach', 'Follow-up', 'Product Introduction',
        'PCB Capability Introduction', 'Quotation', 'Customer Reply'))
);

CREATE INDEX idx_email_templates_owner_category
    ON email_templates (owner_id, category, created_at DESC);

CREATE TABLE email_template_versions (
    id            BIGINT       NOT NULL,
    template_id   BIGINT       NOT NULL,
    version       INT          NOT NULL,
    subject       TEXT         NOT NULL,
    body          TEXT         NOT NULL,
    changed_fields JSONB       NOT NULL,
    created_by    BIGINT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_template_versions PRIMARY KEY (id),
    CONSTRAINT uk_email_template_versions UNIQUE (template_id, version),
    CONSTRAINT fk_email_template_versions_template
        FOREIGN KEY (template_id) REFERENCES email_templates (id)
);

-- ---------------------------------------------------------------------
-- 预览：previewId + 不可变指纹（API-10.02/10.03）
-- 指纹绑定收件人、发件账号、主题、正文、模板版本与附件引用；内容/账号/模板版本
-- 任一变化即指纹不同，send 携带 previewId 时按指纹拒绝。
-- ---------------------------------------------------------------------
CREATE TABLE email_previews (
    id          BIGINT       NOT NULL,
    owner_id    BIGINT       NOT NULL,
    fingerprint VARCHAR(64)  NOT NULL,
    payload     JSONB        NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_previews PRIMARY KEY (id),
    CONSTRAINT ck_email_previews_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_email_previews_owner ON email_previews (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 审批快照：不可变。记录批准人、完整载荷与指纹；过期即「废弃审批」。
-- 发送作业引用 approval_id；worker 按 fingerprint 重核实际内容与快照一致。
-- ---------------------------------------------------------------------
CREATE TABLE email_approvals (
    id           BIGINT       NOT NULL,
    owner_id     BIGINT       NOT NULL,
    preview_id   BIGINT,
    approver_id  BIGINT       NOT NULL,
    approver_email VARCHAR(320),
    fingerprint  VARCHAR(64)  NOT NULL,
    snapshot     JSONB        NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    status       VARCHAR(16)  NOT NULL DEFAULT 'APPROVED',
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_approvals PRIMARY KEY (id),
    CONSTRAINT ck_email_approvals_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_approvals_status CHECK (status = 'APPROVED')
);

CREATE INDEX idx_email_approvals_owner ON email_approvals (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 发送作业：审批后事务内写入（API-10.03）。idempotency_key 唯一保证重试同键
-- 返回同一作业；status 初始 QUEUED，worker 侧推进（ACCEPTED/FAILED 由 J16）。
-- ---------------------------------------------------------------------
CREATE TABLE email_send_jobs (
    id               BIGINT       NOT NULL,
    owner_id         BIGINT       NOT NULL,
    account_id       BIGINT       NOT NULL,
    company_id       BIGINT       NOT NULL,
    contact_id       BIGINT       NOT NULL,
    to_email         VARCHAR(320) NOT NULL,
    subject          TEXT         NOT NULL,
    body             TEXT         NOT NULL,
    template_id      BIGINT,
    template_version INT,
    ai_generated     BOOLEAN      NOT NULL DEFAULT FALSE,
    approval_id      BIGINT       NOT NULL,
    fingerprint      VARCHAR(64)  NOT NULL,
    idempotency_key  VARCHAR(128) NOT NULL,
    status           VARCHAR(32)  NOT NULL DEFAULT 'QUEUED',
    checks           JSONB,
    schedule_at      TIMESTAMPTZ,
    reply_to_email_id BIGINT,
    followup_task_id BIGINT,
    message_id       VARCHAR(255),
    error            VARCHAR(512),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_email_send_jobs PRIMARY KEY (id),
    CONSTRAINT uk_email_send_jobs_idem UNIQUE (owner_id, idempotency_key),
    CONSTRAINT fk_email_send_jobs_account
        FOREIGN KEY (account_id) REFERENCES email_accounts (id),
    CONSTRAINT fk_email_send_jobs_company
        FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_email_send_jobs_contact
        FOREIGN KEY (contact_id) REFERENCES contacts (id),
    CONSTRAINT fk_email_send_jobs_approval
        FOREIGN KEY (approval_id) REFERENCES email_approvals (id),
    CONSTRAINT ck_email_send_jobs_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_send_jobs_status CHECK (status IN ('QUEUED', 'SENDING', 'ACCEPTED', 'FAILED',
        'UNKNOWN', 'BLOCKED', 'PAUSED', 'CANCELLED'))
);

CREATE INDEX idx_email_send_jobs_owner ON email_send_jobs (owner_id, created_at DESC);
CREATE INDEX idx_email_send_jobs_account ON email_send_jobs (account_id, status);

-- ---------------------------------------------------------------------
-- 退订/退信抑制表（API-10.03 预检读取；J14 提供写入与人工关联端点）
-- ---------------------------------------------------------------------
CREATE TABLE email_suppressions (
    id      BIGINT       NOT NULL,
    owner_id BIGINT      NOT NULL,
    email   VARCHAR(320) NOT NULL,
    reason  VARCHAR(32)  NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_suppressions PRIMARY KEY (id),
    CONSTRAINT uk_email_suppressions UNIQUE (owner_id, email, reason),
    CONSTRAINT ck_email_suppressions_reason CHECK (reason IN ('UNSUBSCRIBED', 'BOUNCED', 'INVALID', 'MANUAL'))
);

CREATE INDEX idx_email_suppressions_owner_email ON email_suppressions (owner_id, email);

-- ---------------------------------------------------------------------
-- 收件箱消息（API-10.03 预检读取「未处理回复」；J14 负责 IMAP 同步写入）
-- ---------------------------------------------------------------------
CREATE TABLE email_inbox_messages (
    id         BIGINT       NOT NULL,
    owner_id   BIGINT       NOT NULL,
    message_id VARCHAR(255) NOT NULL,
    from_email VARCHAR(320),
    subject    TEXT,
    status     VARCHAR(32)  NOT NULL DEFAULT 'UNHANDLED',
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_inbox_messages PRIMARY KEY (id),
    CONSTRAINT uk_email_inbox_messages UNIQUE (owner_id, message_id),
    CONSTRAINT ck_email_inbox_messages_status
        CHECK (status IN ('UNHANDLED', 'HANDLED', 'IGNORED'))
);

CREATE INDEX idx_email_inbox_messages_owner_status
    ON email_inbox_messages (owner_id, status, received_at DESC);
