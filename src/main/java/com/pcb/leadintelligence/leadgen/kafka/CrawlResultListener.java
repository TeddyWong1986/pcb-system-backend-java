package com.pcb.leadintelligence.leadgen.kafka;

import com.pcb.leadintelligence.leadgen.service.CrawlTaskService;
import com.pcb.leadintelligence.platform.messaging.EventCodec;
import com.pcb.leadintelligence.platform.messaging.EventContract;
import com.pcb.leadintelligence.platform.messaging.EventEnvelope;
import com.pcb.leadintelligence.platform.messaging.inbox.InboxGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * API 侧结果事件消费（API-04.04）：把 Worker 的采集结果落成结果回执。
 *
 * <p>去重与「提交后确认」全部交给 {@link InboxGuard}：业务（写 crawl_task_results）与
 * Inbox DONE 标记同事务提交，容器在方法正常返回后才确认 offset；重复投递、重投、
 * 业务键冲突都不重跑业务。业务抛异常时容器按退避重投，Inbox 行累计 attempt，超限转死信。
 */
@Component
public class CrawlResultListener {

    private static final Logger log = LoggerFactory.getLogger(CrawlResultListener.class);

    private final EventCodec codec;
    private final InboxGuard inboxGuard;
    private final CrawlTaskService crawlTaskService;

    public CrawlResultListener(EventCodec codec, InboxGuard inboxGuard, CrawlTaskService crawlTaskService) {
        this.codec = codec;
        this.inboxGuard = inboxGuard;
        this.crawlTaskService = crawlTaskService;
    }

    @KafkaListener(
            topics = EventContract.TOPIC_CRAWL_RESULT,
            groupId = "${spring.kafka.consumer.group-id:pcb-api}")
    public void onResult(@Payload String message,
                         @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                         @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
                         @Header(KafkaHeaders.OFFSET) long offset) {
        EventEnvelope envelope = codec.decode(message);
        Map<String, Object> payload = envelope.payload();
        long taskId = number(payload, "taskId");
        int attempt = (int) number(payload, "attempt");
        String businessKey = "crawl_result:" + taskId + ":" + attempt;
        inboxGuard.consume("pcb-api", topic, partition, offset, envelope, businessKey, () -> {
            boolean first = crawlTaskService.recordResult(envelope.ownerId(), taskId, attempt,
                    text(payload, "status"), intValue(payload, "totalFound"), intValue(payload, "importedCount"),
                    intValue(payload, "duplicateCount"), intValue(payload, "failedCount"),
                    text(payload, "terminalReason"), envelope.eventId().toString());
            if (!first) {
                // 唯一键已拦下（同一 attempt 的重复回执）：Inbox 行仍要 DONE，否则重投会再走一遍。
                log.info("结果回执已存在，跳过重复落库 eventId={} taskId={} attempt={}", envelope.eventId(),
                        taskId, attempt);
            }
        });
    }

    private static long number(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalArgumentException("payload 缺少数值字段 " + key);
    }

    private static int intValue(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return 0;
    }

    private static String text(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : String.valueOf(value);
    }
}
