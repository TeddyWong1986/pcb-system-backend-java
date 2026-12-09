package com.pcb.leadintelligence.leadgen.execution;

import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskStatus;
import org.springframework.stereotype.Component;

/**
 * 桩执行器（J09 基座）：返回零结果的成功，计数全为 0。
 *
 * <p>J11 接入真实采集时替换本实现，{@code CrawlTaskService} 与全部并发/故障语义不用改。
 * 桩刻意返回 {@link CrawlTaskStatus#COMPLETED} 而不是 FAILED：基座验证的是运行机制，
 * 「零结果且来源成功为完成」这条业务规则在桩里保持与契约一致。
 */
@Component
public class StubCrawlExecutor implements CrawlExecutor {

    @Override
    public CrawlOutcome execute(CrawlTask task) {
        return new CrawlOutcome(CrawlTaskStatus.COMPLETED, 0, 0, 0, 0, null);
    }
}
