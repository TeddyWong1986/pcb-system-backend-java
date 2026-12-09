package com.pcb.leadintelligence.platform.messaging.outbox;

import com.pcb.leadintelligence.platform.messaging.MessagingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 发布调度（仅 Worker 角色）：定时把待发事件批量推向 Kafka。
 *
 * <p>与 {@code OutboxPublisher.dispatchOnce()} 一一对应：发布器本身无状态、可被测试直接调用，
 * 这里只负责「按节奏调用」。固定延迟而非固定速率：上一轮没发完就不叠下一轮，
 * 避免发布器被调度线程堆积拖垮。
 */
@Component
@ConditionalOnProperty(name = "app.role", havingValue = "worker")
public class OutboxDispatchScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatchScheduler.class);

    private final OutboxPublisher publisher;
    private final MessagingProperties properties;

    public OutboxDispatchScheduler(OutboxPublisher publisher, MessagingProperties properties) {
        this.publisher = publisher;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.messaging.outbox.pollInterval:1s}")
    public void dispatch() {
        try {
            int published = publisher.dispatchOnce();
            if (published > 0) {
                log.debug("Outbox 发布 {} 条事件", published);
            }
        } catch (RuntimeException failure) {
            // 调度线程不能死：发布失败留给下一轮，Outbox 行仍是 PENDING。
            log.error("Outbox 发布本轮失败，留待下轮重试", failure);
        }
    }
}
