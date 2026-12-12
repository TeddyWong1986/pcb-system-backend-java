-- =====================================================================
-- J23 / API-14.04：扩展 Analytics 查询索引
--
-- Analytics 三张报表的固定 SQL 都以「Owner + 时间窗口 + 单公司去重」为主路径：
--   * 来源表现：companies 按 created_at 窗口取 cohort（V1 的
--     idx_companies_owner_created (owner_id, created_at DESC) 已覆盖，不再重复建），
--     再按公司 EXISTS 判断 contacted / replied，JOIN 商机聚合；
--   * 邮件表现：email_send_jobs 按 created_at 窗口聚合（V11 的 owner 索引已覆盖），
--     email_inbox_messages 按 received_at 窗口聚合，回复归属要回查
--     「该公司最近一封已受理发信」的账号；
--   * 转化漏斗：与来源表现同一 cohort，附加商机阶段。
--
-- 因此只补两条缺失的索引。只做增量，不修改已发布的 V1～V20。
-- =====================================================================

-- 入站回复按窗口统计（V11 的 status 前缀索引不覆盖纯时间范围扫描）。
CREATE INDEX IF NOT EXISTS idx_email_inbox_messages_owner_received
    ON email_inbox_messages (owner_id, received_at);

-- 回复归属 / contacted 判定：按公司查该公司的已受理发信记录。
CREATE INDEX IF NOT EXISTS idx_email_send_jobs_owner_company_status
    ON email_send_jobs (owner_id, company_id, status);
