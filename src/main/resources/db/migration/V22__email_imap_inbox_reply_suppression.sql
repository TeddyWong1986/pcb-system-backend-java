-- =====================================================================
-- J14 / API-12.01～12.04：IMAP 收件游标、同步台账、收件箱回复链路列与抑制来源
--
-- 设计依据（api-integration/JAVA-IMPLEMENTATION-TASKS.md J14 + V11/V14/V20 既有结构）：
--   * email_imap_sync_state：每个（Owner、账号、文件夹）一行游标。last_uid 只推进到
--     已处理过的最大 UID；uid_validity 记录邮箱的 UIDVALIDITY，服务器重建邮箱后该值
--     变化，同步必须从 0 重读（否则新 UID 空间里的消息会被永久跳过）；
--   * email_sync_tasks：一次同步一行台账。found/new/matched/unmatched/auto/bounces/
--     duplicates 让「本次同步到底发生了什么」可解释，重复读取只增 duplicates；
--   * email_inbox_messages 补充列：账号归属、IMAP 身份（uid/uid_validity）、引用链
--     （in_reply_to/references）、分类（kind）与关联结论（association/matched_by/
--     matched_send_job_id）、发件显示名与收件人、预览、已读/已处理与抑制痕迹；
--   * 唯一索引 (owner_id, account_id, uid_validity, uid) 是重同步幂等的最后一道闸门：
--     同一 UID 在同一 UIDVALIDITY 下只能落一行；旧行为（J22 写入）uid 为 NULL，
--     部分唯一索引不约束它们。
--
-- 禁止修改已发布的 V1～V21，只允许继续新增 V<n>。
-- =====================================================================

-- ---------------------------------------------------------------------
-- IMAP 同步游标（每个账号每个文件夹一行）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS email_imap_sync_state (
    id             BIGINT      NOT NULL,
    owner_id       BIGINT      NOT NULL,
    account_id     BIGINT      NOT NULL,
    folder         VARCHAR(64) NOT NULL DEFAULT 'INBOX',
    uid_validity   BIGINT,
    last_uid       BIGINT      NOT NULL DEFAULT 0,
    last_synced_at TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_imap_sync_state PRIMARY KEY (id),
    CONSTRAINT uk_email_imap_sync_state UNIQUE (owner_id, account_id, folder)
);

CREATE INDEX IF NOT EXISTS idx_email_imap_sync_state_owner
    ON email_imap_sync_state (owner_id, account_id);

-- ---------------------------------------------------------------------
-- 同步任务台账（一次 sync 一行；FAILED 保留 error 供排障）
-- "new" 是 PostgreSQL 非保留字，可作列名；查询侧一律加双引号引用。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS email_sync_tasks (
    id         BIGINT      NOT NULL,
    owner_id   BIGINT      NOT NULL,
    account_id BIGINT      NOT NULL,
    status     VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
    folder     VARCHAR(64) NOT NULL DEFAULT 'INBOX',
    from_uid   BIGINT      NOT NULL DEFAULT 0,
    found      INT         NOT NULL DEFAULT 0,
    "new"      INT         NOT NULL DEFAULT 0,
    matched    INT         NOT NULL DEFAULT 0,
    unmatched  INT         NOT NULL DEFAULT 0,
    auto       INT         NOT NULL DEFAULT 0,
    bounces    INT         NOT NULL DEFAULT 0,
    duplicates INT         NOT NULL DEFAULT 0,
    error      VARCHAR(512),
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    CONSTRAINT pk_email_sync_tasks PRIMARY KEY (id),
    CONSTRAINT ck_email_sync_tasks_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_email_sync_tasks_owner
    ON email_sync_tasks (owner_id, started_at DESC);

-- ---------------------------------------------------------------------
-- 收件箱补充列（J14）
--
-- 全部 ADD COLUMN IF NOT EXISTS：V20 已给过 direction/company_id/contact_id/body/
-- handled_at/handled_note，本迁移只补 IMAP 与关联结论所需的列，旧行保持可空。
-- ---------------------------------------------------------------------
ALTER TABLE email_inbox_messages
    ADD COLUMN IF NOT EXISTS account_id        BIGINT,
    ADD COLUMN IF NOT EXISTS uid               BIGINT,
    ADD COLUMN IF NOT EXISTS uid_validity      BIGINT,
    ADD COLUMN IF NOT EXISTS in_reply_to       VARCHAR(255),
    ADD COLUMN IF NOT EXISTS references_header TEXT,
    ADD COLUMN IF NOT EXISTS kind              VARCHAR(16)  NOT NULL DEFAULT 'REPLY',
    ADD COLUMN IF NOT EXISTS association       VARCHAR(16)  NOT NULL DEFAULT 'UNMATCHED',
    ADD COLUMN IF NOT EXISTS matched_by        VARCHAR(32),
    ADD COLUMN IF NOT EXISTS matched_send_job_id BIGINT,
    ADD COLUMN IF NOT EXISTS from_name         VARCHAR(255),
    ADD COLUMN IF NOT EXISTS to_email          VARCHAR(320),
    ADD COLUMN IF NOT EXISTS preview           VARCHAR(512),
    ADD COLUMN IF NOT EXISTS read_at           TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS suppressed        BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS suppressed_reason VARCHAR(32),
    ADD COLUMN IF NOT EXISTS rfq_id            BIGINT;

-- 分类与关联都只在三个取值内：枚举越界即数据缺陷，用 CHECK 挡住。
ALTER TABLE email_inbox_messages
    ADD CONSTRAINT ck_email_inbox_messages_kind
        CHECK (kind IN ('REPLY', 'AUTO_REPLY', 'BOUNCE'));
ALTER TABLE email_inbox_messages
    ADD CONSTRAINT ck_email_inbox_messages_association
        CHECK (association IN ('MATCHED', 'MANUAL', 'UNMATCHED'));

-- 重读幂等：同一 UIDVALIDITY 下的同一 UID 只落一行（旧行 uid 为 NULL，不受约束）。
CREATE UNIQUE INDEX IF NOT EXISTS uk_email_inbox_messages_uid
    ON email_inbox_messages (owner_id, account_id, uid_validity, uid)
    WHERE uid IS NOT NULL;

-- 收件箱列表：按关联结论 / 分类 + 时间倒序的主路径。
CREATE INDEX IF NOT EXISTS idx_email_inbox_messages_owner_association
    ON email_inbox_messages (owner_id, association, received_at DESC);
CREATE INDEX IF NOT EXISTS idx_email_inbox_messages_owner_kind
    ON email_inbox_messages (owner_id, kind, received_at DESC);
