package com.pcb.leadintelligence.sales.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 销售事件 Mapper（sales_events，迁移 V20，J22）。
 *
 * <p>商机阶段、RFQ 来源/去重、报价版本与发送/接受/拒绝都写一条事件，
 * 抽屉里的「历史 / 时间线」直接由本表倒序重建 —— 只追加，不更新，不删除。
 */
@Mapper
public interface SalesEventMapper {

    @Insert("""
            INSERT INTO sales_events (id, owner_id, entity_type, entity_id, event, detail, actor, occurred_at)
            VALUES (#{id}, #{ownerId}, #{entityType}, #{entityId}, #{event}, #{detail}, #{actor}, #{occurredAt})
            """)
    int insert(@Param("id") long id,
               @Param("ownerId") long ownerId,
               @Param("entityType") String entityType,
               @Param("entityId") long entityId,
               @Param("event") String event,
               @Param("detail") String detail,
               @Param("actor") String actor,
               @Param("occurredAt") OffsetDateTime occurredAt);

    @Select("""
            SELECT event, detail, actor, occurred_at
              FROM sales_events
             WHERE owner_id = #{ownerId} AND entity_type = #{entityType} AND entity_id = #{entityId}
             ORDER BY occurred_at DESC, id DESC
            """)
    List<EventRow> find(@Param("ownerId") long ownerId,
                        @Param("entityType") String entityType,
                        @Param("entityId") long entityId);

    record EventRow(String event, String detail, String actor, OffsetDateTime occurredAt) {
    }
}
