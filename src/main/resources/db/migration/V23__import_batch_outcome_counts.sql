-- API-08.04：导入批次账本的「逐行结果汇总」列。
--
-- 背景：J12 的 ImportBatchMapper.insertFull/updateStats 与 ImportPipelineService.writeBatchLedger
-- 一直按 created/linked/review/skipped/failed 回写批次汇总，但 V10 只补了 status / file_name /
-- rule_version 等元数据列，这 5 个计数列从未建过——真实库上任何批次汇总回写都会
-- 报 column "created" does not exist（500）。此处补齐，导入历史页与批次详情页才能查回真实结果。
--
-- 增量、无损：全部 NOT NULL DEFAULT 0，历史批次按 0 计，不改动任何既有列与约束。

ALTER TABLE import_batches
    ADD COLUMN IF NOT EXISTS created INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS linked INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS review INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS skipped INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS failed INT NOT NULL DEFAULT 0;
