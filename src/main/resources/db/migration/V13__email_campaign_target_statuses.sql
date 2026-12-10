-- ---------------------------------------------------------------------
-- V13：Campaign 逐收件人状态机对齐发送作业三分法（J15）
--
-- 背景：V12 只允许 PENDING/QUEUED/SENT/BLOCKED/CANCELLED/SKIPPED，但前端详情抽屉
-- 与 mock 契约（front-vue src/mock/handlers/email.ts campView）直接呈现作业状态：
-- PAUSED（暂停）、FAILED（明确失败）、UNKNOWN（结果未知待人工核对）、ACCEPTED
-- （SMTP 明确接受）。若 target 状态集不含这些取值，暂停/失败/未知将无法逐人留痕，
-- 只能退化为 SKIPPED，运维与审计无法区分「被暂停」和「被跳过」。
--
-- 本迁移仅放宽 CHECK 约束，不改列、不迁数据：
--   * 新增 PAUSED / ACCEPTED / FAILED / UNKNOWN；
--   * 保留 SENT（历史数据兼容）与 SKIPPED（草稿重编辑移除的目标）。
-- ---------------------------------------------------------------------

ALTER TABLE email_campaign_targets
    DROP CONSTRAINT IF EXISTS ck_email_campaign_targets_status;

ALTER TABLE email_campaign_targets
    ADD CONSTRAINT ck_email_campaign_targets_status CHECK (status IN (
        'PENDING', 'QUEUED', 'SENDING', 'ACCEPTED', 'SENT', 'FAILED', 'UNKNOWN',
        'BLOCKED', 'PAUSED', 'CANCELLED', 'SKIPPED'));
