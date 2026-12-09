package com.pcb.leadintelligence.platform.messaging.deadletter;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code dead_letter_events} Mapper：只写 SQL。
 *
 * <p>为什么读侧也要有：死信的价值全在「能被找到」。没有按来源与时间的查询，死信表只会长成一个没人看的表。
 */
@Mapper
public interface DeadLetterEventMapper extends BaseMapper<DeadLetterEvent> {

    /** 按来源类型与时间倒序（运维定位入口）。 */
    @Select("""
            SELECT * FROM dead_letter_events
             WHERE source_type = #{sourceType}
             ORDER BY occurred_at DESC, id DESC
             LIMIT #{limit}
            """)
    List<DeadLetterEvent> findRecentBySource(@Param("sourceType") String sourceType,
                                             @Param("limit") int limit);

    /** 某条原始记录的死信留档（重放前先看「已经试过几次」）。 */
    @Select("""
            SELECT * FROM dead_letter_events
             WHERE source_type = #{sourceType} AND source_id = #{sourceId}
             ORDER BY occurred_at DESC, id DESC
            """)
    List<DeadLetterEvent> findForSource(@Param("sourceType") String sourceType,
                                        @Param("sourceId") String sourceId);

    /** 告警口径：一段时间内的死信条数。 */
    @Select("""
            SELECT COUNT(*) FROM dead_letter_events
             WHERE occurred_at >= #{since}
            """)
    long countSince(@Param("since") OffsetDateTime since);
}
