package com.pcb.leadintelligence.leadgen.domain;

import java.util.Set;

/**
 * {@code crawl_tasks.status} 取值（数据库 CHECK 约束 {@code ck_crawl_tasks_status} 兜底）。
 *
 * <p>集中成常量而不是散落字符串：终态判定是「取消与完成竞态」「旧 attempt 不覆盖终态」两条
 * 业务规则的判据，写错一个字母不会编译失败，只会在生产里让任务永远停在 RUNNING。
 */
public final class CrawlTaskStatus {

    public static final String PENDING = "PENDING";

    public static final String RUNNING = "RUNNING";

    public static final String COMPLETED = "COMPLETED";

    public static final String PARTIAL_SUCCESS = "PARTIAL_SUCCESS";

    public static final String FAILED = "FAILED";

    public static final String CANCELLED = "CANCELLED";

    public static final String DEAD_LETTER = "DEAD_LETTER";

    /** 终态集合：进入其中任一状态后不再执行、也不再被取消或旧结果改写。 */
    private static final Set<String> TERMINAL =
            Set.of(COMPLETED, PARTIAL_SUCCESS, CANCELLED, DEAD_LETTER);

    private CrawlTaskStatus() {
    }

    public static boolean isTerminal(String status) {
        return status != null && TERMINAL.contains(status);
    }

    /** 是否仍在运行队列里（可被抢占、可被取消）。 */
    public static boolean isActive(String status) {
        return PENDING.equals(status) || RUNNING.equals(status);
    }
}
