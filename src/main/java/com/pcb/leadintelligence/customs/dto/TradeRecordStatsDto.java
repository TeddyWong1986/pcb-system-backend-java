package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code TradeRecordStats}：交易列表统计（契约 TradeRecordStats）。
 *
 * <p>不同币种不汇总（DATA-SOURCE §5）：{@code currencies} 只列出现的币种代码，
 * {@code unknownValue} 是 value 为 null 的行数（以「未知」而非 0 表达）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeRecordStatsDto {

    private long total;
    private long linked;
    private long unlinked;
    private long pcbHs;
    private long unknownValue;
    private List<String> currencies;

    public TradeRecordStatsDto() {
    }

    public TradeRecordStatsDto(long total, long linked, long unlinked, long pcbHs,
                               long unknownValue, List<String> currencies) {
        this.total = total;
        this.linked = linked;
        this.unlinked = unlinked;
        this.pcbHs = pcbHs;
        this.unknownValue = unknownValue;
        this.currencies = currencies == null ? List.of() : currencies;
    }

    public long getTotal() { return total; }
    public long getLinked() { return linked; }
    public long getUnlinked() { return unlinked; }
    public long getPcbHs() { return pcbHs; }
    public long getUnknownValue() { return unknownValue; }
    public List<String> getCurrencies() { return currencies; }
}
