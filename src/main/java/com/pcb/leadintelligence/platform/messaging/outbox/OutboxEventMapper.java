package com.pcb.leadintelligence.platform.messaging.outbox;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code outbox_events} Mapper：只负责 SQL，不承载业务规则。
 *
 * <p>抢占用 {@code FOR UPDATE SKIP LOCKED}：多个 Worker 同时扫同一批待发行时，后到者跳过被锁的行而不是排队等待，
 * 也不会把同一事件取两次。这一步必须在<b>短事务</b>里完成——拿锁后只做「标记租约」，发送在事务外进行，
 * 否则一次 Kafka 超时会把整批待发行锁住几十秒（见 {@code BACKEND-DEPLOYMENT.md}）。
 */
@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {

    /**
     * 显式 INSERT：uuid / jsonb 列必须 CAST。
     *
     * <p>不能用 MyBatis-Plus 的 {@code BaseMapper.insert}：它按实体字段类型绑定，
     * uuid 列收到 character varying、jsonb 列收到 character varying，PostgreSQL 直接拒绝
     * （{@code column "event_id" is of type uuid but expression is of type character varying}）。
     * {@code jdbcType=OTHER} 在 prepared statement 下同样不稳，CAST 才是方言无关的写法。
     */
    @Insert("""
            INSERT INTO outbox_events
                (event_id, owner_id, aggregate_type, aggregate_id, event_type, topic, partition_key,
                 schema_version, attempt, trace_id, occurred_at, payload, status, available_at,
                 publish_attempts, created_at)
            VALUES
                (CAST(#{eventId} AS uuid), #{ownerId}, #{aggregateType}, #{aggregateId}, #{eventType},
                 #{topic}, #{partitionKey}, #{schemaVersion}, #{attempt}, #{traceId}, #{occurredAt},
                 CAST(#{payload} AS jsonb), #{status}, #{availableAt}, #{publishAttempts}, #{createdAt})
            """)
    int insertEvent(@Param("eventId") String eventId,
                    @Param("ownerId") long ownerId,
                    @Param("aggregateType") String aggregateType,
                    @Param("aggregateId") long aggregateId,
                    @Param("eventType") String eventType,
                    @Param("topic") String topic,
                    @Param("partitionKey") String partitionKey,
                    @Param("schemaVersion") int schemaVersion,
                    @Param("attempt") int attempt,
                    @Param("traceId") String traceId,
                    @Param("occurredAt") OffsetDateTime occurredAt,
                    @Param("payload") String payload,
                    @Param("status") String status,
                    @Param("availableAt") OffsetDateTime availableAt,
                    @Param("publishAttempts") int publishAttempts,
                    @Param("createdAt") OffsetDateTime createdAt);

    /**
     * 抢占一批待发行事件：只取已到期、未被他人持有有效租约的行，就地打上本次租约。
     *
     * <p>为什么在一条语句里「选 + 标」：分两步做（先 SELECT ... FOR UPDATE 再 UPDATE）会多一次往返，
     * 且中间任何异常都会留下锁；{@code UPDATE ... WHERE event_id IN (子查询)} 让选与标在同一个原子步骤完成。
     *
     * @param now       当前时刻（由应用传入而非 {@code now()}，便于测试注入时间）
     * @param leaseUntil 租约到期时刻
     */
    @Select("""
            WITH claimed AS (
                SELECT event_id
                FROM outbox_events
                WHERE status IN ('PENDING', 'FAILED')
                  AND available_at <= #{now}
                  AND (lease_expires_at IS NULL OR lease_expires_at < #{now})
                ORDER BY available_at, event_id
                LIMIT #{batchSize}
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_events o
               SET lease_owner = #{leaseOwner},
                   lease_token = CAST(#{leaseToken} AS uuid),
                   lease_expires_at = #{leaseUntil}
              FROM claimed
             WHERE o.event_id = claimed.event_id
            RETURNING o.event_id, o.owner_id, o.aggregate_type, o.aggregate_id, o.event_type,
                      o.topic, o.partition_key, o.schema_version, o.attempt, o.trace_id,
                      o.occurred_at, o.payload, o.status, o.publish_attempts, o.lease_token
            """)
    List<OutboxEvent> claimBatch(@Param("leaseOwner") String leaseOwner,
                                 @Param("leaseToken") String leaseToken,
                                 @Param("now") OffsetDateTime now,
                                 @Param("leaseUntil") OffsetDateTime leaseUntil,
                                 @Param("batchSize") int batchSize);

    /**
     * 按租约确认发布成功。
     *
     * <p>{@code lease_token} 条件不可省：确认后崩溃又过了租约期，另一 Worker 已重投并可能再次确认；
     * 若不带 token，先前的确认会把新租约的行误标为已发布。返回 0 说明租约已被别人接管，本 Worker 应放弃该行。
     */
    @Update("""
            UPDATE outbox_events
               SET status = 'PUBLISHED',
                   published_at = #{now},
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL,
                   last_error = NULL
             WHERE event_id = CAST(#{eventId} AS uuid)
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND status IN ('PENDING', 'FAILED')
            """)
    int markPublished(@Param("eventId") String eventId,
                      @Param("leaseToken") String leaseToken,
                      @Param("now") OffsetDateTime now);

    /**
     * 发布失败：累加投递次数并退避，超过上限进死信。
     *
     * <p>用一条 CASE 表达式决定终态，而不是在 Java 里先读再写：多 Worker 下读-判-写会互相覆盖。
     */
    @Update("""
            UPDATE outbox_events
               SET publish_attempts = publish_attempts + 1,
                   last_error = #{error},
                   available_at = #{nextAttemptAt},
                   status = CASE WHEN publish_attempts + 1 >= #{maxAttempts}
                                 THEN 'DEAD_LETTER' ELSE 'FAILED' END,
                   lease_owner = NULL,
                   lease_token = NULL,
                   lease_expires_at = NULL
             WHERE event_id = CAST(#{eventId} AS uuid)
               AND lease_token = CAST(#{leaseToken} AS uuid)
               AND status IN ('PENDING', 'FAILED')
            """)
    int markFailed(@Param("eventId") String eventId,
                   @Param("leaseToken") String leaseToken,
                   @Param("error") String error,
                   @Param("nextAttemptAt") OffsetDateTime nextAttemptAt,
                   @Param("maxAttempts") int maxAttempts);

    /** 取一条事件（发布器按需重读 payload；也用于测试与审计）。 */
    @Select("SELECT * FROM outbox_events WHERE event_id = CAST(#{eventId} AS uuid)")
    OutboxEvent findById(@Param("eventId") String eventId);

    /** 积压指标：待发行（含失败待重试）的事件数与最老一条的等待时长。 */
    @Select("""
            SELECT COUNT(*) AS pending,
                   COALESCE(EXTRACT(EPOCH FROM (now() - MIN(occurred_at))), 0) AS oldest_age_seconds
            FROM outbox_events
            WHERE status IN ('PENDING', 'FAILED')
            """)
    Backlog backlog();

    /** 死信计数（按状态，便于告警阈值判断）。 */
    @Select("SELECT COUNT(*) FROM outbox_events WHERE status = #{status}")
    long countByStatus(@Param("status") String status);

    /** 积压投影。 */
    class Backlog {

        private Long pending;

        private Double oldestAgeSeconds;

        public Long getPending() {
            return pending;
        }

        public void setPending(Long pending) {
            this.pending = pending;
        }

        public Double getOldestAgeSeconds() {
            return oldestAgeSeconds;
        }

        public void setOldestAgeSeconds(Double oldestAgeSeconds) {
            this.oldestAgeSeconds = oldestAgeSeconds;
        }
    }
}
