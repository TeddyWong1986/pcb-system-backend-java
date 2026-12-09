package com.pcb.leadintelligence.platform.messaging.observability;

import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.platform.messaging.deadletter.DeadLetterEventMapper;
import com.pcb.leadintelligence.platform.messaging.inbox.InboxRecordMapper;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxEventMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 消息与作业积压指标（J09「积压指标可审计」）。
 *
 * <p>全部是 gauge：Micrometer 在每次抓取时回调取数，Actuator／Prometheus 抓取即得当前积压，
 * 不需要额外的推送通道。指标名与取值口径与 {@link MessagingHealthIndicator} 一致，
 * 便于「健康端点说不清时看指标」。
 */
@Component
public class MessagingBacklogMetrics implements MeterBinder {

    private final OutboxEventMapper outboxEvents;
    private final InboxRecordMapper inboxRecords;
    private final DeadLetterEventMapper deadLetters;
    private final CrawlTaskMapper crawlTasks;

    public MessagingBacklogMetrics(OutboxEventMapper outboxEvents, InboxRecordMapper inboxRecords,
                                   DeadLetterEventMapper deadLetters, CrawlTaskMapper crawlTasks) {
        this.outboxEvents = outboxEvents;
        this.inboxRecords = inboxRecords;
        this.deadLetters = deadLetters;
        this.crawlTasks = crawlTasks;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        registry.gauge("pcb.messaging.outbox.pending", outboxEvents, mapper -> mapper.countByStatus("PENDING"));
        registry.gauge("pcb.messaging.outbox.failed", outboxEvents, mapper -> mapper.countByStatus("FAILED"));
        registry.gauge("pcb.messaging.outbox.dead_letter", outboxEvents, mapper -> mapper.countByStatus("DEAD_LETTER"));
        registry.gauge("pcb.messaging.inbox.failed", inboxRecords, mapper -> mapper.countByStatus("FAILED"));
        registry.gauge("pcb.messaging.inbox.dead_letter", inboxRecords, mapper -> mapper.countByStatus("DEAD_LETTER"));
        registry.gauge("pcb.messaging.dead_letter.count",
                deadLetters, mapper -> mapper.countSince(OffsetDateTime.now(ZoneOffset.UTC).minusDays(1)));
        registry.gauge("pcb.leadgen.pending", crawlTasks, mapper -> mapper.countByStatus().stream()
                .filter(row -> "PENDING".equals(row.getStatus()))
                .mapToLong(CrawlTaskMapper.StatusCount::getTotal)
                .sum());
    }
}
