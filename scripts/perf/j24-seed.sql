-- J24 / Q-30：性能与对账用的固定数据集（首期规模：1,000 企业 + 3,000 联系人 + 500 入站邮件）。
--
-- 口径：
--   * 只写本批次前缀（domain `j24-seed-%`、email `%@j24-seed.example`、message_id `j24-seed-%`），
--     开头先按同一前缀清理，脚本可重复执行；
--   * ID 用 9e17 段的固定区间，避开应用侧雪花 ID（约 1.9e18），不会与真实数据冲突；
--   * 归属取 users 表第一个 Owner（单 Owner 部署口径，见 D-M1-01）。
--
-- 用法：
--   psql -h 127.0.0.1 -p 55432 -U postgres -d pcb_j24_e2e -f scripts/perf/j24-seed.sql
--   （清理：psql ... -c "SELECT j24_cleanup()" 或重新执行本脚本）
\set ON_ERROR_STOP on

BEGIN;

DELETE FROM email_inbox_messages WHERE message_id LIKE 'j24-seed-%';
DELETE FROM contacts WHERE email LIKE '%@j24-seed.example';
DELETE FROM companies WHERE domain LIKE 'j24-seed-%';

INSERT INTO companies (id, owner_id, company_name, normalized_name, website, domain,
                       country_code, country_name, city, industry, company_type, employee_size,
                       currency, source, source_label, pcb_related, lead_status, lead_grade,
                       lead_score, completeness, state, version, created_at, updated_at)
SELECT 900000000000000000 + i,
       o.id,
       'J24 Seed Company ' || i,
       'company ' || i,
       'https://j24-seed-' || i || '.example',
       'j24-seed-' || i || '.example',
       (ARRAY['DE', 'US', 'CN', 'JP', 'GB'])[1 + (i % 5)],
       (ARRAY['Germany', 'United States', 'China', 'Japan', 'United Kingdom'])[1 + (i % 5)],
       'City ' || i,
       (ARRAY['Automotive', 'Industrial', 'Consumer Electronics', 'Medical', 'Telecom'])[1 + (i % 5)],
       'OEM',
       (ARRAY['11-50', '51-200', '201-500', '500+'])[1 + (i % 4)],
       'USD',
       (ARRAY['GOOGLE', 'CUSTOMS', 'WEBSITE', 'B2B', 'CSV_IMPORT'])[1 + (i % 5)],
       'J24 perf fixture',
       (i % 3 = 0),
       (ARRAY['NEW', 'VERIFIED', 'QUALIFIED', 'CONTACTED', 'REPLIED'])[1 + (i % 5)],
       (ARRAY['A', 'B', 'C', 'D'])[1 + (i % 4)],
       40 + (i % 60),
       (i % 100),
       'active',
       0,
       now() - (i || ' minutes')::interval,
       now() - (i || ' minutes')::interval
FROM users o, generate_series(1, 1000) AS i
ORDER BY o.id
LIMIT 1000;

INSERT INTO contacts (id, owner_id, company_id, full_name, first_name, last_name, job_title,
                      department, email, email_status, source, source_url, country, version,
                      created_at, updated_at)
SELECT 900000000000100000 + (row_number() OVER (ORDER BY c.id, k)),
       c.owner_id,
       c.id,
       'J24 Seed Contact ' || (900000000000000000 + k) || '-' || k,
       'Seed',
       'Contact',
       (ARRAY['Procurement Manager', 'Engineering Manager', 'Buyer', 'CEO'])[1 + (k % 4)],
       'Purchasing',
       'j24.seed.' || (c.id - 900000000000000000) || '.' || k || '@j24-seed.example',
       'UNVERIFIED',
       'CSV_IMPORT',
       'https://j24-seed.example/contact',
       'Germany',
       0,
       now(),
       now()
FROM companies c, generate_series(1, 3) AS k
WHERE c.domain LIKE 'j24-seed-%';

INSERT INTO email_inbox_messages (id, owner_id, message_id, from_email, subject, status, received_at)
SELECT 900000000000200000 + i,
       o.id,
       'j24-seed-' || i || '@j24-seed.example',
       'j24.seed.' || i || '@j24-seed.example',
       'Re: RFQ for ' || i || ' layers PCB',
       (ARRAY['UNHANDLED', 'HANDLED', 'IGNORED'])[1 + (i % 3)],
       now() - (i || ' hours')::interval
FROM users o, generate_series(1, 500) AS i
ORDER BY o.id
LIMIT 500;

COMMIT;

SELECT 'companies' AS dataset, COUNT(*) FROM companies WHERE domain LIKE 'j24-seed-%'
UNION ALL SELECT 'contacts', COUNT(*) FROM contacts WHERE email LIKE '%@j24-seed.example'
UNION ALL SELECT 'inbox', COUNT(*) FROM email_inbox_messages WHERE message_id LIKE 'j24-seed-%';
