package com.pcb.leadintelligence.platform.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaZKBroker;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 临时探针：确认本机能否在测试 JVM 内起一个真实 Kafka（KRaft），不依赖 Docker。
 */
class EmbeddedKafkaSmokeTest {

    @Test
    void embeddedBrokerStarts() {
        EmbeddedKafkaBroker broker = new EmbeddedKafkaZKBroker(1, false, 1, EventContract.TOPIC_CRAWL_COMMAND);
        broker.afterPropertiesSet();
        try {
            assertThat(broker.getBrokersAsString()).isNotBlank();
            System.out.println("BROKERS=" + broker.getBrokersAsString());
        } finally {
            broker.destroy();
        }
    }
}
