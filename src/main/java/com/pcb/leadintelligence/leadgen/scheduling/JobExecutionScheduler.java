package com.pcb.leadintelligence.leadgen.scheduling;

import com.pcb.leadintelligence.leadgen.service.CrawlTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 作业抢占调度（仅 Worker 角色）：按节奏抢占到期任务并执行。
 *
 * <p>与 {@code CrawlTaskService.tickOnce()} 一一对应。单线程串行抢占是刻意选择：
 * {@code claimBatch} 已用 {@code FOR UPDATE SKIP LOCKED} 保证多个 Worker 实例不会抢到同一行，
 * 串行只是把「同一实例内不并发执行同一任务」变成显式约束，避免租约与 attempt 语义被并发搅乱。
 */
@Component
@ConditionalOnProperty(name = "app.role", havingValue = "worker")
public class JobExecutionScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobExecutionScheduler.class);

    private final CrawlTaskService crawlTaskService;

    public JobExecutionScheduler(CrawlTaskService crawlTaskService) {
        this.crawlTaskService = crawlTaskService;
    }

    @Scheduled(fixedDelayString = "${app.messaging.job.pollInterval:5s}")
    public void tick() {
        try {
            int executed = crawlTaskService.tickOnce();
            if (executed > 0) {
                log.info("作业调度本轮执行 {} 条任务", executed);
            }
        } catch (RuntimeException failure) {
            // 调度线程不能死：抢占/执行异常留给下一轮，失败写回已在 tickOnce 内处理。
            log.error("作业调度本轮失败，留待下轮", failure);
        }
    }
}
