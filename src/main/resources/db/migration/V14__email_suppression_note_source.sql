-- J15：抑制名单契约补齐（前端 SuppressionListView 依赖 type/note/source/removed 字段）。
-- type 区分地址级（EMAIL）与域名级（DOMAIN）抑制；removed_* 支持软删除以保留审计痕迹。

ALTER TABLE email_suppressions ADD COLUMN IF NOT EXISTS type VARCHAR(8) NOT NULL DEFAULT 'EMAIL';
ALTER TABLE email_suppressions ADD COLUMN IF NOT EXISTS note TEXT;
ALTER TABLE email_suppressions ADD COLUMN IF NOT EXISTS source VARCHAR(64);
ALTER TABLE email_suppressions ADD COLUMN IF NOT EXISTS removed_at TIMESTAMPTZ;
ALTER TABLE email_suppressions ADD COLUMN IF NOT EXISTS removed_by VARCHAR(64);

-- V11 的唯一索引不支持软删除后重新添加：改为部分唯一索引（仅未删除行）。
DROP INDEX IF EXISTS idx_email_suppressions_owner_email_reason;
CREATE UNIQUE INDEX IF NOT EXISTS idx_email_suppressions_owner_email_reason
    ON email_suppressions (owner_id, email, reason)
    WHERE removed_at IS NULL;
