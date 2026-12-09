-- J09 / API-04.03：采集结果回执表。
--
-- 为什么要独立一张表而不是只改 crawl_tasks 的计数列：
--   * crawl_tasks 的计数是「作业自己写下的终态」，属于执行侧权威副本；
--   * 结果事件（pcb.crawl.result.v1）经 Kafka 到达 API 侧后，需要一个可审计、可重放的落点。
--     把回执写进独立表，重复投递与乱序（旧 attempt 迟到）都能被一条唯一约束挡住，
--     而不会去覆盖作业的终态——这正是 TEST-PLAN Q-14「终态不会被旧 attempt 的消息覆盖」的
--     数据库层落点。
--
-- 唯一键 (task_id, attempt) 是幂等约束本身：同一作业的同一次尝试只能有一条回执。
-- 重复消息走 ON CONFLICT DO NOTHING，业务副作用不会发生第二次。
CREATE TABLE crawl_task_results (
    id              BIGINT       NOT NULL,
    task_id         BIGINT       NOT NULL,
    owner_id        BIGINT       NOT NULL,
    attempt         INT          NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    total_found     INT          NOT NULL DEFAULT 0,
    imported_count  INT          NOT NULL DEFAULT 0,
    duplicate_count INT          NOT NULL DEFAULT 0,
    failed_count    INT          NOT NULL DEFAULT 0,
    terminal_reason VARCHAR(64),
    event_id        UUID         NOT NULL,
    recorded_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_crawl_task_results PRIMARY KEY (id),
    CONSTRAINT uk_crawl_task_results_attempt UNIQUE (task_id, attempt),
    CONSTRAINT fk_crawl_task_results_task
        FOREIGN KEY (task_id) REFERENCES crawl_tasks (id) ON DELETE CASCADE,
    CONSTRAINT ck_crawl_task_results_attempt CHECK (attempt >= 1),
    CONSTRAINT ck_crawl_task_results_status
        CHECK (status IN ('COMPLETED', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELLED', 'DEAD_LETTER'))
);

-- 审计索引：按 Owner 看最近的采集回执（运维与「样例事件可审计」的读取入口）。
CREATE INDEX idx_crawl_task_results_owner
    ON crawl_task_results (owner_id, recorded_at DESC);

-- 重放索引：按事件 ID 回溯「这条事件落了哪条回执」。
CREATE INDEX idx_crawl_task_results_event
    ON crawl_task_results (event_id);
