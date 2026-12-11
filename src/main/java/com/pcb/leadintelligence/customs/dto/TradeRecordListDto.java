package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code TradeRecordListPage}：交易列表分页响应（契约）。
 *
 * <p>{@code stats} 基于当前筛选条件下的全部可见记录计算，不受分页影响
 * （与 Vue Mock 口径一致：筛选后 1 条，stats 仍显示全量口径）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeRecordListDto {

    private List<TradeRecordDto> records;
    private long total;
    private int page;
    private int size;
    private TradeRecordStatsDto stats;

    public TradeRecordListDto() {
    }

    public TradeRecordListDto(List<TradeRecordDto> records, long total, int page, int size,
                              TradeRecordStatsDto stats) {
        this.records = records == null ? List.of() : records;
        this.total = total;
        this.page = page;
        this.size = size;
        this.stats = stats;
    }

    public List<TradeRecordDto> getRecords() { return records; }
    public void setRecords(List<TradeRecordDto> records) { this.records = records; }
    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }
    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
    public TradeRecordStatsDto getStats() { return stats; }
    public void setStats(TradeRecordStatsDto stats) { this.stats = stats; }
}
