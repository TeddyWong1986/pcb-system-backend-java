package com.pcb.leadintelligence.leadgen.execution;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskStatus;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/**
 * 桩执行器（J09 基座）：返回零结果的成功，计数全为 0。
 *
 * <p>J11 已接入 {@link HttpCrawlExecutor}：Worker/Collector 角色走 HTTP 采集，
 * 本桩在其余角色（api / migration / mock-upstream）保留——基座验证的是运行机制，
 * 「零结果且来源成功为完成」这条业务规则在桩里保持与契约一致。
 */
@Component
@Conditional(StubCrawlExecutorRoleCondition.class)
public class StubCrawlExecutor implements CrawlExecutor {

    @Override
    public CrawlOutcome execute(CrawlTask task) {
        return new CrawlOutcome(CrawlTaskStatus.COMPLETED, 0, 0, 0, 0, null);
    }
}
