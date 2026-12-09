package com.pcb.leadintelligence.leadgen.execution;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;

/**
 * 采集执行器：把「一次作业尝试」变成结果。J09 只冻结接口与桩实现，真实采集在 J11 接入。
 *
 * <p>为什么是接口而不是直接写死在 Service 里：作业运行基座（抢占、租约、终态栅栏）必须与
 * 「怎么抓数据」解耦——基座的测试要能在没有任何外部供应商的情况下跑通（Q-13/Q-14 故障注入），
 * 而真实采集的测试要能反复注入超时、部分失败与取消。把两者拆开后，各自的测试互不拖累。
 */
public interface CrawlExecutor {

    /**
     * 执行一次采集尝试。
     *
     * <p>实现必须快速失败：把「上游超时」变成异常，由 {@code CrawlTaskService} 统一走
     * 失败退避/死信路径；不要在实现里吞异常返回空结果，否则「失败重试」永远不会发生。
     *
     * @param task 已抢占的任务（含本次 attempt 与租约）
     * @return 本次尝试的计数与终态状态
     */
    CrawlOutcome execute(CrawlTask task);

    /** 一次尝试的结果。计数语义见 API-CONTRACT.md §4：零结果且来源成功为完成。 */
    record CrawlOutcome(String status, int totalFound, int importedCount, int duplicateCount,
                        int failedCount, String terminalReason) {

        public CrawlOutcome {
            if (status == null || status.isBlank()) {
                throw new IllegalArgumentException("status is required");
            }
        }
    }
}
