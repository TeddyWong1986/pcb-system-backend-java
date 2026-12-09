package com.pcb.leadintelligence.platform.messaging.inbox;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;

/**
 * {@code consumer_inbox} Mapper：只负责 SQL，不承载业务规则。
 */
@Mapper
public interface InboxRecordMapper extends BaseMapper<InboxRecord> {

    /**
     * 尝试认领一次消费（插入 PROCESSING 行）。
     *
     * <p>用 {@code ON CONFLICT DO NOTHING} 而不是「先查再插」：查-插之间有两个消费者同时到达的窗口，
     * 只有唯一约束能真正拦住。返回 0 表示本组已经见过这个 eventId。
     *
     * @return 1=认领成功（首次见到）；0=重复投递，调用方直接确认 offset
     */
    @Update("""
            INSERT INTO consumer_inbox
                (id, consumer_group, event_id, topic, partition_no, offset_no,
                 business_key, payload_hash, status, attempt, received_at)
            VALUES
                (#{id}, #{consumerGroup}, CAST(#{eventId} AS uuid), #{topic}, #{partitionNo}, #{offsetNo},
                 #{businessKey}, #{payloadHash}, 'PROCESSING', 1, #{now})
            ON CONFLICT (consumer_group, event_id) DO NOTHING
            """)
    int claim(@Param("id") long id,
              @Param("consumerGroup") String consumerGroup,
              @Param("eventId") String eventId,
              @Param("topic") String topic,
              @Param("partitionNo") Integer partitionNo,
              @Param("offsetNo") Long offsetNo,
              @Param("businessKey") String businessKey,
              @Param("payloadHash") String payloadHash,
              @Param("now") OffsetDateTime now);

    /**
     * 业务处理成功：同一事务里置 DONE。提交之后才允许确认 offset（否则「已确认但业务没提交」会丢事件）。
     */
    @Update("""
            UPDATE consumer_inbox
               SET status = 'DONE', processed_at = #{now}, last_error = NULL
             WHERE consumer_group = #{consumerGroup} AND event_id = CAST(#{eventId} AS uuid) AND status = 'PROCESSING'
            """)
    int markDone(@Param("consumerGroup") String consumerGroup,
                 @Param("eventId") String eventId,
                 @Param("now") OffsetDateTime now);

    /**
     * 业务处理失败：累加尝试次数，超过上限进死信。
     *
     * <p>失败行保留在 Inbox 里（status=FAILED）而不是删掉重来：删掉会让「重投」变成「重新执行业务」，
     * 而重试次数就没地方累计了。Kafka 重投同一 eventId 时会撞唯一键，因此失败重试由调用方
     * 直接重跑业务动作（同一行 UPDATE），不走 claim。
     */
    @Update("""
            UPDATE consumer_inbox
               SET attempt = attempt + 1,
                   last_error = #{error},
                   status = CASE WHEN attempt + 1 >= #{maxAttempts} THEN 'DEAD_LETTER' ELSE 'FAILED' END
             WHERE consumer_group = #{consumerGroup} AND event_id = CAST(#{eventId} AS uuid)
               AND status IN ('PROCESSING', 'FAILED')
            """)
    int markFailed(@Param("consumerGroup") String consumerGroup,
                   @Param("eventId") String eventId,
                   @Param("error") String error,
                   @Param("maxAttempts") int maxAttempts);

    /**
     * 可重试的失败行（Kafka 没重投但进程已重启的情况）。
     *
     * <p>重启后内存里的重试计划全丢，只能靠库里的 FAILED 行找回——这是「崩溃重启无重复副作用」的证据面。
     */
    @Select("""
            SELECT * FROM consumer_inbox
             WHERE consumer_group = #{consumerGroup}
               AND status = 'FAILED'
               AND attempt < #{maxAttempts}
             ORDER BY received_at
             LIMIT #{batchSize}
            """)
    java.util.List<InboxRecord> findRetryable(@Param("consumerGroup") String consumerGroup,
                                              @Param("maxAttempts") int maxAttempts,
                                              @Param("batchSize") int batchSize);

    /** 查一行（测试与审计用）。 */
    @Select("""
            SELECT * FROM consumer_inbox
             WHERE consumer_group = #{consumerGroup} AND event_id = CAST(#{eventId} AS uuid)
            """)
    InboxRecord find(@Param("consumerGroup") String consumerGroup, @Param("eventId") String eventId);

    /**
     * 业务键是否已被别的消息 ID 处理过（第二道去重闸门）。
     *
     * <p>为什么需要：发布器「确认后崩溃」会重投同一 eventId（唯一键拦住），但上游也可能在
     * 任务重试时生成<b>新</b> eventId 却携带同一业务结果——此时唯一键拦不住，只能靠业务键。
     */
    @Select("""
            SELECT COUNT(*) FROM consumer_inbox
             WHERE consumer_group = #{consumerGroup}
               AND business_key = #{businessKey}
               AND status = 'DONE'
               AND event_id <> CAST(#{eventId} AS uuid)
            """)
    long countDoneByBusinessKey(@Param("consumerGroup") String consumerGroup,
                                @Param("businessKey") String businessKey,
                                @Param("eventId") String eventId);

    /** 按状态计数（积压与死信告警）。 */
    @Select("SELECT COUNT(*) FROM consumer_inbox WHERE status = #{status}")
    long countByStatus(@Param("status") String status);
}
