package com.pcb.leadintelligence.platform.messaging.observability;

import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.platform.messaging.deadletter.DeadLetterEventMapper;
import com.pcb.leadintelligence.platform.messaging.inbox.InboxRecordMapper;
import com.pcb.leadintelligence.platform.messaging.outbox.OutboxEventMapper;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 消息基座健康指标（J09「积压指标可审计」）。
 *
 * <p>刻意做成 {@code HealthIndicator} 而不是 {@code HealthContributor} 树：J09 只需要一个
 * 「消息基座是否还活着、积压多大」的读面，{@code /actuator/health} 里直接可见，
 * 死信与积压数字也一并给出——告警可以直接盯这个端点，不必再接一套查询接口。
 *
 * <p>状态口径：Outbox 待发 / Inbox 失败 / 24 小时死信数任一不为 0 即 {@code UP} 但带详情
 * （它们是「排队中」不是「故障」）；查询本身抛异常才 {@code DOWN}。
 *
 * <p>骨架期（{@code local} profile）没有库，指标查询必然抛异常把聚合健康拖成 DOWN；
 * 由 {@code management.health.messaging.enabled=false} 停掉装配，api / worker profile
 * 不设置该项（{@code matchIfMissing=true}），指标照常生效。
 */
@Component("messaging")
@ConditionalOnProperty(prefix = "management.health.messaging", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class MessagingHealthIndicator implements HealthIndicator {

    private final OutboxEventMapper outboxEvents;
    private final InboxRecordMapper inboxRecords;
    private final DeadLetterEventMapper deadLetters;
    private final CrawlTaskMapper crawlTasks;

    public MessagingHealthIndicator(OutboxEventMapper outboxEvents, InboxRecordMapper inboxRecords,
                                    DeadLetterEventMapper deadLetters, CrawlTaskMapper crawlTasks) {
        this.outboxEvents = outboxEvents;
        this.inboxRecords = inboxRecords;
        this.deadLetters = deadLetters;
        this.crawlTasks = crawlTasks;
    }

    @Override
    public Health health() {
        Map<String, Object> details = new LinkedHashMap<>();
        try {
            details.put("outboxPending", outboxEvents.countByStatus("PENDING"));
            details.put("outboxFailed", outboxEvents.countByStatus("FAILED"));
            details.put("outboxDeadLetter", outboxEvents.countByStatus("DEAD_LETTER"));
            details.put("inboxFailed", inboxRecords.countByStatus("FAILED"));
            details.put("inboxDeadLetter", inboxRecords.countByStatus("DEAD_LETTER"));
            details.put("deadLetterLast24h", deadLetters.countSince(
                    OffsetDateTime.now(ZoneOffset.UTC).minusHours(24)));
            Double oldestDue = crawlTasks.oldestDueAgeSeconds(OffsetDateTime.now(ZoneOffset.UTC));
            details.put("oldestPendingTaskAgeSeconds", oldestDue == null ? null : oldestDue.longValue());
            return Health.up().withDetails(details).build();
        } catch (RuntimeException failure) {
            return Health.down(failure).build();
        }
    }
}
