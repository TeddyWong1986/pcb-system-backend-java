package com.pcb.leadintelligence.platform.messaging;

/**
 * 事件封套的冻结约定（J09，API-04.03）。
 *
 * <p>冻结内容只有四样：<b>topic 名</b>、<b>schema 版本</b>、<b>路由键</b>、<b>attempt 规则</b>。
 * 它们一旦上线就被生产者和消费者同时依赖，改名的代价是双写双读的灰度期，所以在这里写死并配契约测试。
 *
 * <p>封套本身见 {@link EventEnvelope}：{@code eventId, eventType, schemaVersion, ownerId,
 * aggregateId, attempt, occurredAt, traceId, payload}（BACKEND-DEPLOYMENT.md「事件封套至少包含」）。
 *
 * <h2>为什么 attempt 是「已尝试次数」而不是「第几次重投」</h2>
 * 发布重试和业务重试是两件不同的事：
 * <ul>
 *   <li>{@link EventEnvelope#attempt()} 是<b>业务尝试号</b>，由创建事件的一方决定（例如采集作业第 3 次执行），
 *       消费端用它拒绝过期尝试的结果（Q-14「终态不会被旧 attempt 的消息覆盖」）；</li>
 *   <li>投递重试次数记在 {@code outbox_events.publish_attempts}，属于运行基座，不进封套 ——
 *       否则同一条业务事件每次重发都换一个 attempt，消费端会把它当成新尝试。</li>
 * </ul>
 */
public final class EventContract {

    /** 采集命令：API 受理任务后发出，Worker 抢占并执行。 */
    public static final String TOPIC_CRAWL_COMMAND = "pcb.crawl.command.v1";

    /** 采集结果：Worker 执行完回写，API 侧据此更新任务计数。 */
    public static final String TOPIC_CRAWL_RESULT = "pcb.crawl.result.v1";

    /** 当前唯一的 schema 版本。加字段不改版本；改语义或删字段才升版本，且新旧版本要能并存消费。 */
    public static final int SCHEMA_VERSION = 1;

    /** 事件类型：与 topic 一一对应，消费端按 eventType 分派，不靠 topic 猜。 */
    public static final String EVENT_CRAWL_COMMAND = "crawl.command.issued";

    public static final String EVENT_CRAWL_RESULT = "crawl.result.recorded";

    /** 聚合类型，写进 Outbox 便于按业务对象回溯。 */
    public static final String AGGREGATE_CRAWL_TASK = "crawl_task";

    // ---------------------------------------------------------------------
    // CHG-02（M1-CONTRACT-FREEZE §9）：J13 邮件发送事件。
    // 邮件受理后发出 email.send.queued，worker 侧（J16）消费受理 QUEUED 作业。
    // ---------------------------------------------------------------------

    /** 邮件发送命令 topic：受理作业入队后发出，Worker 消费真实发送。 */
    public static final String TOPIC_EMAIL_SEND = "pcb.email.send.v1";

    /** 事件类型：邮件作业已受理（QUEUED）。 */
    public static final String EVENT_EMAIL_SEND_QUEUED = "email.send.queued";

    /** 事件类型：SMTP 明确接受（记录接受事实，审计链完整）。 */
    public static final String EVENT_EMAIL_SEND_ACCEPTED = "email.send.accepted";

    /** 事件类型：业务拦截（抑制/未处理回复/失效审批等，保留可审计原因）。 */
    public static final String EVENT_EMAIL_SEND_BLOCKED = "email.send.blocked";

    /** 事件类型：结果未知（停止盲目重发，待人工核对）。 */
    public static final String EVENT_EMAIL_SEND_UNKNOWN = "email.send.unknown";

    /** 聚合类型：发送作业。 */
    public static final String AGGREGATE_EMAIL_SEND_JOB = "email_send_job";

    private EventContract() {
    }

    /**
     * 路由键：按聚合 ID 分区，保证同一个任务的命令与结果进同一分区、保持顺序。
     *
     * <p>为什么不是按 ownerId：一个 Owner 的任务量可能远大于其他 Owner，按 owner 分区会倾斜；
     * 而顺序只需要在单个任务内保证。
     */
    public static String partitionKey(String aggregateType, long aggregateId) {
        return aggregateType + ":" + aggregateId;
    }

    /** 事件类型是否已冻结（消费端只处理认识的类型，其余直接丢弃并记录，避免未知类型进死信淹没告警）。 */
    public static boolean isKnownEventType(String eventType) {
        return EVENT_CRAWL_COMMAND.equals(eventType) || EVENT_CRAWL_RESULT.equals(eventType)
                || EVENT_EMAIL_SEND_QUEUED.equals(eventType)
                || EVENT_EMAIL_SEND_ACCEPTED.equals(eventType)
                || EVENT_EMAIL_SEND_BLOCKED.equals(eventType)
                || EVENT_EMAIL_SEND_UNKNOWN.equals(eventType);
    }
}
