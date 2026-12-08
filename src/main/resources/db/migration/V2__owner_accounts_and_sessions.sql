-- V2：Owner 账号与认证会话（J05 / API-03.01～03.02）。
--
-- 依据 M1-CONTRACT-FREEZE.md §2.1：
--   D-M1-01  V1 单角色 OWNER；users 保留 owner_id 列，M1 不做多租户隔离（一个 Owner 一个用户）。
--   D-M1-02  本迁移不写任何默认管理员密码；Owner 由部署者显式命令创建（--init-owner）。
--   D-M1-03  M1 不提供自助找回，只提供运维侧重置（同一 init-owner 命令带 --reset-password）。
--   D-M1-27  refresh 原文只存在于 HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth 的 cookie，
--            服务端只保存 SHA-256 摘要（refresh_digest），泄露数据库拿不到可用令牌。
--
-- 表结构约定与 V1 一致：BIGINT 主键应用层生成、owner_id 归属列、created_at/updated_at 为 timestamptz。

CREATE TABLE users (
    id                  BIGINT       PRIMARY KEY,
    owner_id            BIGINT       NOT NULL,
    email               VARCHAR(254) NOT NULL,
    normalized_email    VARCHAR(254) NOT NULL,
    display_name        VARCHAR(128),
    password_hash       VARCHAR(255) NOT NULL,
    role                VARCHAR(16)  NOT NULL DEFAULT 'OWNER',
    state               VARCHAR(16)  NOT NULL DEFAULT 'active',
    password_changed_at TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_users_role CHECK (role IN ('OWNER')),
    CONSTRAINT ck_users_state CHECK (state IN ('active', 'disabled'))
);

COMMENT ON TABLE users IS 'Owner 账号（M1 单角色 OWNER，D-M1-01）；密码为 Spring PasswordEncoder 强哈希（D-M1-02）';
COMMENT ON COLUMN users.normalized_email IS '小写去空白后的邮箱，唯一性判定用；email 保留部署者输入的大小写';
COMMENT ON COLUMN users.owner_id IS '归属 ID；M1 与 id 相同，保留该列以便 M2 拆多租户时无需改业务表';

-- 登录按规范化邮箱查找，且必须全局唯一：M1 只有一种账号，重名会让归属判定出现歧义。
CREATE UNIQUE INDEX uk_users_normalized_email ON users (normalized_email);
CREATE INDEX idx_users_owner ON users (owner_id);

CREATE TABLE auth_sessions (
    id                  VARCHAR(64)  PRIMARY KEY,
    user_id             BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    owner_id            BIGINT       NOT NULL,
    refresh_digest      CHAR(64)     NOT NULL,
    previous_digest     CHAR(64),
    previous_expires_at TIMESTAMPTZ,
    state               VARCHAR(16)  NOT NULL DEFAULT 'active',
    issued_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_refreshed_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    idle_expires_at     TIMESTAMPTZ  NOT NULL,
    absolute_expires_at TIMESTAMPTZ  NOT NULL,
    revoked_at          TIMESTAMPTZ,
    revoked_reason      VARCHAR(64),
    client_ip           VARCHAR(64),
    user_agent          VARCHAR(256),
    CONSTRAINT ck_auth_sessions_state CHECK (state IN ('active', 'revoked', 'expired'))
);

COMMENT ON TABLE auth_sessions IS '认证会话：access JWT 用 sid 关联，refresh 只存摘要并原子轮换（API-CONTRACT.md §2）';
COMMENT ON COLUMN auth_sessions.refresh_digest IS '当前 refresh 原文的 SHA-256 十六进制摘要；原文只在浏览器 cookie 中';
COMMENT ON COLUMN auth_sessions.previous_digest IS '上一枚 refresh 摘要，仅用于识别「窗口内并发撞车」与「窗口外重放」';
COMMENT ON COLUMN auth_sessions.previous_expires_at IS '上一枚摘要的容忍截止时间；超过即视为重放并撤销整个会话';
COMMENT ON COLUMN auth_sessions.idle_expires_at IS '空闲过期（默认 7 天），每次刷新后顺延';
COMMENT ON COLUMN auth_sessions.absolute_expires_at IS '绝对过期（默认 30 天），刷新不顺延，到时必须重新登录';

CREATE INDEX idx_auth_sessions_user_state ON auth_sessions (user_id, state);
CREATE INDEX idx_auth_sessions_expiry ON auth_sessions (absolute_expires_at) WHERE state = 'active';

-- 刷新时按摘要反查会话，是全表唯一的登录态热路径；没有这个索引每次刷新都会退化成顺序扫描。
CREATE UNIQUE INDEX uk_auth_sessions_refresh_digest ON auth_sessions (refresh_digest);

-- 上一枚摘要只在「识别并发撞车 / 窗口外重放」时查一次，用部分索引即可。
CREATE INDEX idx_auth_sessions_previous_digest ON auth_sessions (previous_digest)
    WHERE previous_digest IS NOT NULL;

-- 已用过的 refresh 摘要。只保留「当前」与「上一枚」两列时，攻击者晚两次轮换再重放就查不到了，
-- 等于给被盗令牌留了一条永远可用的后门；这里按摘要留档，任何用过的旧值再次出现都能被识别为
-- 重放并撤销整条会话（TEST-PLAN Q-06「窗口外旧 refresh 重用撤销」）。行随会话级联删除，不会无限增长。
CREATE TABLE auth_refresh_history (
    digest     CHAR(64)    PRIMARY KEY,
    session_id VARCHAR(64) NOT NULL REFERENCES auth_sessions (id) ON DELETE CASCADE,
    used_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE auth_refresh_history IS '已轮换掉的 refresh 摘要留档；命中即判定为重放并撤销会话';
