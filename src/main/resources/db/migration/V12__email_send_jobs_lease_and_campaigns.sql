-- J15 / API-11：发送作业租约与抢占列、Campaign 批次表。
--
-- 设计依据（api-integration/BACKEND-DEPLOYMENT.md「发送事务」+ API-CONTRACT.md「邮件受理」）：
--   * 邮件执行前通过短事务检查抑制、待处理回复、审批指纹、账号限额及状态，
--     抢占发送权并持久化 SENDING 与稳定 Message-ID；SMTP 已开始交互后记录实际结果；
--   * email_send_jobs 补租约列（lease_owner/lease_token/lease_expires_at/attempt），
--     多 Worker 并发抢占用 FOR UPDATE SKIP LOCKED + attempt 栅栏防重复发信；
--   * smtp_message_id 存 SMTP 服务器返回的 Message-ID（明确接受）；message_id 存
--     本地生成的稳定 Message-ID（首次抢占时写入，跨重试不变，审计与核对用）；
--   * worker_checks：发信前重校验快照（入队前与发信前双重校验，拒绝保留可审计原因）；
--   * reconcile：人工核对结果（result/at/by/note），UNKNOWN 停止盲目重发后由人工核对；
--   * next_attempt_at：临时失败有限次退避重试的下次可抢时间；max_attempts 上限；
--   * email_campaigns / email_campaign_targets：Campaign 受理与逐收件人审批。
--     campaign_id 回填到 email_send_jobs，供作业列表/详情展示批次归属。

-- ---------------------------------------------------------------------
-- email_send_jobs 扩展（J15）
-- ---------------------------------------------------------------------
ALTER TABLE email_send_jobs
    ADD COLUMN campaign_id   BIGINT,
    ADD COLUMN lease_owner   VARCHAR(64),
    ADD COLUMN lease_token   UUID,
    ADD COLUMN lease_expires_at TIMESTAMPTZ,
    ADD COLUMN attempt       INT NOT NULL DEFAULT 0,
    ADD COLUMN max_attempts  INT NOT NULL DEFAULT 3,
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN smtp_message_id VARCHAR(255),
    ADD COLUMN worker_checks JSONB,
    ADD COLUMN reconcile JSONB,
    ADD COLUMN sent_at       TIMESTAMPTZ,
    ADD COLUMN blocked_reason VARCHAR(512);

CREATE INDEX idx_email_send_jobs_claim
    ON email_send_jobs (status, next_attempt_at, schedule_at, created_at)
    WHERE status = 'QUEUED';
CREATE INDEX idx_email_send_jobs_campaign
    ON email_send_jobs (campaign_id, status);

-- ---------------------------------------------------------------------
-- Campaign 批次（API-11）
-- ---------------------------------------------------------------------
CREATE TABLE email_campaigns (
    id            BIGINT       NOT NULL,
    owner_id      BIGINT       NOT NULL,
    name          VARCHAR(200) NOT NULL,
    template_id   BIGINT,
    account_id    BIGINT       NOT NULL,
    status        VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    schedule_at   TIMESTAMPTZ,
    approved_at   TIMESTAMPTZ,
    approved_by   BIGINT,
    target_count  INT          NOT NULL DEFAULT 0,
    sent_count    INT          NOT NULL DEFAULT 0,
    blocked_count INT          NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_email_campaigns PRIMARY KEY (id),
    CONSTRAINT fk_email_campaigns_account
        FOREIGN KEY (account_id) REFERENCES email_accounts (id),
    CONSTRAINT fk_email_campaigns_template
        FOREIGN KEY (template_id) REFERENCES email_templates (id),
    CONSTRAINT ck_email_campaigns_status CHECK (status IN (
        'DRAFT', 'SCHEDULED', 'RUNNING', 'PAUSED', 'COMPLETED', 'CANCELLED'))
);

CREATE INDEX idx_email_campaigns_owner ON email_campaigns (owner_id, created_at DESC);

-- ---------------------------------------------------------------------
-- Campaign 逐收件人目标（逐人审批：approve 时逐目标预检，阻断者留原因）
-- ---------------------------------------------------------------------
CREATE TABLE email_campaign_targets (
    id          BIGINT       NOT NULL,
    campaign_id BIGINT       NOT NULL,
    owner_id    BIGINT       NOT NULL,
    company_id  BIGINT       NOT NULL,
    contact_id  BIGINT       NOT NULL,
    email       VARCHAR(320) NOT NULL,
    status      VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    reason      VARCHAR(512),
    send_job_id BIGINT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_campaign_targets PRIMARY KEY (id),
    CONSTRAINT uk_email_campaign_targets_job UNIQUE (send_job_id),
    CONSTRAINT fk_email_campaign_targets_campaign
        FOREIGN KEY (campaign_id) REFERENCES email_campaigns (id),
    CONSTRAINT fk_email_campaign_targets_company
        FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_email_campaign_targets_contact
        FOREIGN KEY (contact_id) REFERENCES contacts (id),
    CONSTRAINT ck_email_campaign_targets_status CHECK (status IN (
        'PENDING', 'QUEUED', 'SENT', 'BLOCKED', 'CANCELLED', 'SKIPPED'))
);

CREATE INDEX idx_email_campaign_targets_campaign
    ON email_campaign_targets (campaign_id, status);
