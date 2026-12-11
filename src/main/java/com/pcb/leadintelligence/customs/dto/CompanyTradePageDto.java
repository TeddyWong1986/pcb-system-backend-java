package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code CompanyTradePage}：公司交易 Tab 分页结果（契约 CompanyTradePage）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyTradePageDto {

    private List<TradeRecordDto> records;
    private long total;
    private int page;
    private int size;
    private CompanyTradeSummaryDto summary;

    public CompanyTradePageDto() {
    }

    public CompanyTradePageDto(List<TradeRecordDto> records, long total, int page, int size,
                                CompanyTradeSummaryDto summary) {
        this.records = records == null ? List.of() : records;
        this.total = total;
        this.page = page;
        this.size = size;
        this.summary = summary;
    }

    public List<TradeRecordDto> getRecords() { return records; }
    public long getTotal() { return total; }
    public int getPage() { return page; }
    public int getSize() { return size; }
    public CompanyTradeSummaryDto getSummary() { return summary; }
}
