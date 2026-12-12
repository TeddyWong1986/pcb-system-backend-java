package com.pcb.leadintelligence.sales.support;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.sales.mapper.OpportunityMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Set;

/**
 * 商机写入器：商机模块与 RFQ/报价联动共用的唯一入口。
 *
 * <p>抽出来的原因是 RFQ 建单可以「顺带建商机」、报价发出会推进商机阶段——
 * 如果让 RFQ 服务反向调用 {@code SalesService}，三个服务会形成环。这里只依赖
 * {@link OpportunityMapper} 与 {@link SalesEvents}，谁都能用，且编号/事件口径只有一份。
 */
@Component
public class OpportunityWriter {

    private final OpportunityMapper mapper;
    private final SalesEvents events;

    public OpportunityWriter(OpportunityMapper mapper, SalesEvents events) {
        this.mapper = mapper;
        this.events = events;
    }

    /** 新建商机并记事件，返回业务编号（{@code OPP-0001}）。 */
    public String create(long ownerId, long companyId, Long contactId, String name, BigDecimal value,
                         String currency, String stage, LocalDate expectedCloseDate, String detail) {
        String code = mapper.nextCode();
        OffsetDateTime now = SalesSupport.now();
        mapper.insert(IdWorker.getId(), ownerId, code, companyId, contactId, name, value, currency,
                stage, expectedCloseDate, null, null, 1L, now, now);
        Long id = mapper.findIdByCode(ownerId, code);
        events.record(ownerId, SalesEvents.OPPORTUNITY, id, "Opportunity created",
                detail == null ? name + " · " + stage : detail);
        return code;
    }

    /**
     * 只前进不回退地推进阶段（RFQ 建单 → RFQ_RECEIVED、报价发出 → QUOTATION_SENT）。
     *
     * <p>{@code fromStages} 只列出「允许被自动推进」的当前阶段：已经处于抽样、谈判、
     * 赢单、输单时保持不动，自动化不应该把人工推进的阶段「拉回去」。
     */
    public void advance(long ownerId, long opportunityId, Set<String> fromStages, String targetStage) {
        OpportunityMapper.BasicRow row = mapper.findById(ownerId, opportunityId);
        if (row == null || SalesSupport.CLOSED_STAGES.contains(row.stage())) {
            return;
        }
        if (!fromStages.contains(row.stage())) {
            return;
        }
        mapper.advanceStage(opportunityId, ownerId, targetStage, SalesSupport.now());
        events.record(ownerId, SalesEvents.OPPORTUNITY, opportunityId, "Stage moved",
                row.stage() + " → " + targetStage + " (automatic)", "System");
    }
}
