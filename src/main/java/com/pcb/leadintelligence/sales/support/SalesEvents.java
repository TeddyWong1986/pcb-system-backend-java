package com.pcb.leadintelligence.sales.support;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.sales.dto.SalesDtos;
import com.pcb.leadintelligence.sales.mapper.SalesEventMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 销售事件记录器（sales_events）。
 *
 * <p>所有写操作都在同一事务里追加一条事件，抽屉的「历史 / 时间线」只读本表：
 * 不解析审计日志、不按当前状态回推过去——已经发生的事不能被后续编辑改写。
 *
 * <p>事件文案保持短句（与原型一致），金额与编号放在 {@code detail} 里，
 * 前端直接把 {@code event} 作为主行、{@code detail} 作为副行渲染。
 */
@Component
public class SalesEvents {

    public static final String OPPORTUNITY = "opportunity";
    public static final String RFQ = "rfq";
    public static final String QUOTATION = "quotation";

    private final SalesEventMapper mapper;

    public SalesEvents(SalesEventMapper mapper) {
        this.mapper = mapper;
    }

    public void record(long ownerId, String entityType, long entityId, String event, String detail) {
        record(ownerId, entityType, entityId, event, detail, "Owner");
    }

    public void record(long ownerId, String entityType, long entityId, String event, String detail,
                       String actor) {
        mapper.insert(IdWorker.getId(), ownerId, entityType, entityId, event,
                SalesSupport.trimToNull(detail), actor == null ? "Owner" : actor, SalesSupport.now());
    }

    /** 历史（新 → 旧），Vue 直接按数组顺序渲染。 */
    public List<SalesDtos.SalesEventView> history(long ownerId, String entityType, long entityId) {
        return mapper.find(ownerId, entityType, entityId).stream()
                .map(row -> new SalesDtos.SalesEventView(
                        SalesSupport.epochMillis(row.occurredAt()),
                        row.event(), row.detail(), row.actor()))
                .toList();
    }
}
