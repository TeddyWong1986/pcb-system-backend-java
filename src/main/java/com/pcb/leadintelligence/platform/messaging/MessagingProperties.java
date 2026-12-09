package com.pcb.leadintelligence.platform.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 消息与作业运行基座的部署参数（{@code app.messaging.*}）。
 *
 * <p>全部带默认值：没有这些配置进程也要能起来，否则一次配置漏项就会把 Worker 变成启动失败。
 * 取值口径来自 {@code BACKEND-DEPLOYMENT.md}「数据与故障恢复」：租约要短于重试窗口、
 * 退避要有上限、死信阈值要能算清最大占用时间。
 */
@ConfigurationProperties(prefix = "app.messaging")
public class MessagingProperties {

    private final Outbox outbox = new Outbox();
    private final Inbox inbox = new Inbox();
    private final Job job = new Job();

    public Outbox getOutbox() {
        return outbox;
    }

    public Inbox getInbox() {
        return inbox;
    }

    public Job getJob() {
        return job;
    }

    /** Outbox 发布器参数。 */
    public static class Outbox {

        /** 每轮最多抢占的事件数：一轮要在一个短事务里完成，不能贪多。 */
        private int batchSize = 50;

        /** 发布器租约：超过这个时间没确认，其他 Worker 可以认为发布者已死并重投。 */
        private Duration leaseDuration = Duration.ofSeconds(30);

        /** 同一事件最多发布几次，超过进死信（at-least-once 下这是唯一的止损闸门）。 */
        private int maxAttempts = 10;

        /** 退避基数，第 n 次失败等待 base * 2^(n-1)，上限 {@link #maxBackoff}。 */
        private Duration baseBackoff = Duration.ofSeconds(2);

        private Duration maxBackoff = Duration.ofMinutes(5);

        /** 发布轮询间隔。Kafka 正常时这是空转成本，异常时决定恢复延迟。 */
        private Duration pollInterval = Duration.ofSeconds(1);

        /** 单条发送的等待上限：超时按失败处理并退避，不阻塞整轮。 */
        private Duration sendTimeout = Duration.ofSeconds(10);

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public Duration getLeaseDuration() {
            return leaseDuration;
        }

        public void setLeaseDuration(Duration leaseDuration) {
            this.leaseDuration = leaseDuration;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getBaseBackoff() {
            return baseBackoff;
        }

        public void setBaseBackoff(Duration baseBackoff) {
            this.baseBackoff = baseBackoff;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }

        public Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public Duration getSendTimeout() {
            return sendTimeout;
        }

        public void setSendTimeout(Duration sendTimeout) {
            this.sendTimeout = sendTimeout;
        }
    }

    /** 消费端参数。 */
    public static class Inbox {

        /** 消费组名；Inbox 唯一键的第一段，换组等于换一份去重账本。 */
        private String consumerGroup = "pcb-worker";

        /** 处理失败后的有限重试次数，耗尽进死信。 */
        private int maxAttempts = 5;

        private Duration baseBackoff = Duration.ofSeconds(1);

        private Duration maxBackoff = Duration.ofMinutes(2);

        public String getConsumerGroup() {
            return consumerGroup;
        }

        public void setConsumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getBaseBackoff() {
            return baseBackoff;
        }

        public void setBaseBackoff(Duration baseBackoff) {
            this.baseBackoff = baseBackoff;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }
    }

    /** 作业抢占参数。 */
    public static class Job {

        /** 每轮最多抢占的作业数。 */
        private int batchSize = 20;

        /** 作业租约；执行时间超过它的作业会被其他 Worker 判死并重投。 */
        private Duration leaseDuration = Duration.ofMinutes(2);

        /** 抢占轮询间隔。 */
        private Duration pollInterval = Duration.ofSeconds(5);

        private Duration baseBackoff = Duration.ofSeconds(5);

        private Duration maxBackoff = Duration.ofMinutes(10);

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public Duration getLeaseDuration() {
            return leaseDuration;
        }

        public void setLeaseDuration(Duration leaseDuration) {
            this.leaseDuration = leaseDuration;
        }

        public Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public Duration getBaseBackoff() {
            return baseBackoff;
        }

        public void setBaseBackoff(Duration baseBackoff) {
            this.baseBackoff = baseBackoff;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }
    }
}
