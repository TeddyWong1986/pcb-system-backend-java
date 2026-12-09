package com.pcb.leadintelligence.leadgen.kafka;

import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.platform.messaging.EventCodec;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.MessagingProperties;
import com.pcb.leadintelligence.platform.messaging.inbox.InboxGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * Worker 侧命令事件消费（API-04.03）：把「受理」与「执行」解耦的那一环。
 *
 * <p>命令到达时把还没跑过的任务变成可抢占，执行仍由 {@code JobExecutionScheduler} 批量抢占完成——
 * 这样单条命令事件的重投不会绕过 Inbox 去重，也不会让「一条命令」直接触发一整次执行。
 * 去重与提交后确认同样交给 {@link InboxGuard}。
 */
@Component
public class CrawlCommandListener {

    private static final Logger log = LoggerFactory.getLogger(CrawlCommandListener.class);

    private final EventCodec codec;
    private final InboxGuard inboxGuard;
    private final CrawlTaskMapper taskMapper;
    private final MessagingProperties properties;
    private final TransactionTemplate tx;

    public CrawlCommandListener(EventCodec codec, InboxGuard inboxGuard, CrawlTaskMapper taskMapper,
                                MessagingProperties properties, TransactionTemplate tx) {
        this.codec = codec;
        this.inboxGuard = inboxGuard;
        this.taskMapper = taskMapper;
        this.properties = properties;
        this.tx = tx;
    }

    @KafkaListener(
            topics = EventContract.TOPIC_CRAWL_COMMAND,
            groupId = "${app.messaging.inbox.consumerGroup:pcb-worker}")
    public void onCommand(@Payload String message,
                          @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                          @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
                          @Header(KafkaHeaders.OFFSET) long offset) {
        EventEnvelope envelope = codec.decode(message);
        Map<String, Object> payload = envelope.payload();
        long taskId = ((Number) payload.get("taskId")).longValue();
        String businessKey = "crawl_command:" + taskId;
        inboxGuard.consume(properties.getInbox().getConsumerGroup(), topic, partition, offset, envelope,
                businessKey, () -> tx.executeWithoutResult(status -> {
                    int touched = taskMapper.makeDue(taskId, OffsetDateTime.now(ZoneOffset.UTC));
                    if (touched == 0) {
                        // 已在执行/退避/终态：命令事件迟到或重复，直接确认 offset。
                        log.info("命令事件未改变任务状态（已执行/退避/终态）taskId={}", taskId);
                    }
                }));
    }
}
