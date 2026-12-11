package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code CompanyTradeSummary}：公司交易 Tab 汇总（契约 CompanyTradeSummary）。
 *
 * <p>不同币种不汇总（DATA-SOURCE §5）：{@code valueByCurrency} 按币种分桶，
 * {@code lastPcb} 为最近一笔 PCB_HS 记录的日期（无可时 null），{@code unknownValue}
 * 是 value 为 null 的行数。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyTradeSummaryDto {

    private long total;
    private long pcbHs;
    private String lastPcb;
    private Map<String, BigDecimal> valueByCurrency = new HashMap<>();
    private long unknownValue;

    public CompanyTradeSummaryDto() {
    }

    public CompanyTradeSummaryDto(long total, long pcbHs, String lastPcb,
                                  Map<String, BigDecimal> valueByCurrency, long unknownValue) {
        this.total = total;
        this.pcbHs = pcbHs;
        this.lastPcb = lastPcb;
        this.valueByCurrency = valueByCurrency == null ? new HashMap<>() : valueByCurrency;
        this.unknownValue = unknownValue;
    }

    public long getTotal() { return total; }
    public long getPcbHs() { return pcbHs; }
    public String getLastPcb() { return lastPcb; }
    public Map<String, BigDecimal> getValueByCurrency() { return valueByCurrency; }
    public long getUnknownValue() { return unknownValue; }
}
