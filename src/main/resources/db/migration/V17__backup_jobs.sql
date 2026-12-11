-- J18 / API-17.03：数据库备份作业表。
--
-- 为什么单独一张表而不是塞进 owner_settings：
--   * 备份是「作业生命周期」（RUNNING → COMPLETED/FAILED + 租约 + 保留清理），
--     与设置文档（版本化 JSONB）语义完全不同，混存会让保留清理去改设置行。
--   * 并发控制需要跨 Owner 唯一（一个实例同一时刻只允许一个 pg_dump），
--     owner_settings 的 uk(owner_id) 表达不了实例级互斥。
--
-- 安全（SECURITY.md §11）：
--   * 备份文件由 pg_dump 生成，内容只含 credential_vault 的 AES-256-GCM 密文
--     与 owner_settings 的脱敏 JSON——数据库里本来就没有明文凭据，
--     因此备份文件同样不含明文凭据（Q-17：响应/日志/备份元数据只含脱敏信息）。
--   * error 列只记失败类别与已脱敏的命令摘要，不记连接口令。
--   * 启动/完成/失败均写 audit_events（entity_type='backup'），after_data 只记
--     jobId/type/status/sizeBytes/checksum——永不记文件路径中的凭据或命令行口令。

CREATE TABLE backup_jobs (
    id             BIGINT       NOT NULL,
    owner_id       BIGINT       NOT NULL,
    type           VARCHAR(16)  NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    started_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at    TIMESTAMPTZ,
    size_bytes     BIGINT,
    checksum       VARCHAR(64),
    error          TEXT,
    note           VARCHAR(512),
    retention_days INT          NOT NULL DEFAULT 30,
    created_by     BIGINT,
    lease_owner    VARCHAR(128),
    lease_expires_at TIMESTAMPTZ,
    CONSTRAINT pk_backup_jobs PRIMARY KEY (id),
    CONSTRAINT ck_backup_jobs_type CHECK (type IN ('SCHEDULED', 'MANUAL')),
    CONSTRAINT ck_backup_jobs_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_backup_jobs_retention CHECK (retention_days >= 1),
    CONSTRAINT ck_backup_jobs_size CHECK (size_bytes IS NULL OR size_bytes >= 0)
);

-- 并发判定与历史列表：RUNNING 判定走 (status, lease_expires_at)，
-- 历史按 owner 倒序（GET /backups）。
CREATE INDEX idx_backup_jobs_status_lease
    ON backup_jobs (status, lease_expires_at);
CREATE INDEX idx_backup_jobs_owner_started
    ON backup_jobs (owner_id, started_at DESC);
