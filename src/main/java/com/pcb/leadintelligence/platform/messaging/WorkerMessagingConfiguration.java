package com.pcb.leadintelligence.platform.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Worker 角色装配：只有 {@code app.role=worker} 才启用调度与（随属性开关的）Kafka 消费。
 *
 * <p>API 角色不装配本类，因此 {@code @Scheduled} 的发布器与作业循环不会启动——
 * API 进程只做「受理 + 写 Outbox」，投递与执行由 Worker 承担。测试里直接调
 * {@code dispatchOnce()／tickOnce()}，不依赖调度线程。
 */
@Configuration
@ConditionalOnProperty(name = "app.role", havingValue = "worker")
@EnableScheduling
public class WorkerMessagingConfiguration {
}
