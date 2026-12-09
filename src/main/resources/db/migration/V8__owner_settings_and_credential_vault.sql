-- J10 / API-17.01：Owner 设置与凭据库。
--
-- 为什么设置单独一张表而不是塞进 users：
--   * 设置是「版本化文档」（version 乐观锁），写入频率低、按 area 分节；
--     users 是登录主体，混入设置会把 token 刷新与产品名保存耦合在一个事务里。
--   * Vue 设置页按 area 保存（general/followup/ai），通用设施（数据源凭据）也在同一张表里，
--     但用 scope 列区分，不靠表数量管理。
--
-- 为什么凭据单独一张表（credential_vault）而不是 settings 的 JSON 列：
--   * 密文只允许出现在这一张表，任何设置查询/导出 SQL 都不可能 JOIN 出密钥；
--   * 轮换只需要 UPDATE 一行（key_version + ciphertext），设置文档不受影响；
--   * 审计只记 reference_key 与 key_version，永远不记密文。
--
-- 加密由应用层完成（AES-256-GCM，主密钥来自环境变量），数据库只存密文与提示。
-- 密文列永不被 GET /settings 或任何导出端点读取。

CREATE TABLE owner_settings (
    id           BIGINT       NOT NULL,
    owner_id     BIGINT       NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 1,
    general      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    followup     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    ai           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   BIGINT,
    CONSTRAINT pk_owner_settings PRIMARY KEY (id),
    CONSTRAINT uk_owner_settings_owner UNIQUE (owner_id),
    CONSTRAINT ck_owner_settings_version CHECK (version >= 1)
);

-- 凭据库：每个 (owner, scope, reference_key) 至多一条当前密文。
-- scope 是模块名（leadgen/smtp/imap/ai/...），reference_key 是模块内稳定引用（source 配置等）。
CREATE TABLE credential_vault (
    id            BIGINT       NOT NULL,
    owner_id      BIGINT       NOT NULL,
    scope         VARCHAR(32)  NOT NULL,
    reference_key VARCHAR(128) NOT NULL,
    ciphertext    TEXT         NOT NULL,
    key_version   INT          NOT NULL DEFAULT 1,
    masked_hint   VARCHAR(32),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    rotated_at    TIMESTAMPTZ,
    CONSTRAINT pk_credential_vault PRIMARY KEY (id),
    CONSTRAINT uk_credential_vault_scope UNIQUE (owner_id, scope, reference_key),
    CONSTRAINT ck_credential_vault_scope CHECK (scope <> ''),
    CONSTRAINT ck_credential_vault_key_version CHECK (key_version >= 1)
);

-- 审计索引：按 Owner 查最近凭据轮换（SECURITY.md 要求轮换可审计）。
CREATE INDEX idx_credential_vault_owner
    ON credential_vault (owner_id, rotated_at DESC);
