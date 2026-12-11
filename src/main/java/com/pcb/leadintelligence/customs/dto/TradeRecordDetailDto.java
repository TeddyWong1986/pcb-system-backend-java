package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code TradeRecordDetail}：交易详情（契约 TradeRecordDetail extends TradeRecordRow）。
 *
 * <p>{@code history} 为审计事件列表（关联/取消关联），{@code at} 为 epoch 毫秒。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeRecordDetailDto extends TradeRecordDto {

    private List<HistoryEntry> history = List.of();

    public TradeRecordDetailDto() {
    }

    public TradeRecordDetailDto(TradeRecordDto row, List<HistoryEntry> history) {
        super();
        copyFrom(row);
        this.history = history == null ? List.of() : history;
    }

    public List<HistoryEntry> getHistory() { return history; }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class HistoryEntry {
        private long at;
        private String event;
        private String reason;

        public HistoryEntry() {
        }

        public HistoryEntry(long at, String event, String reason) {
            this.at = at;
            this.event = event;
            this.reason = reason;
        }

        public long getAt() { return at; }
        public String getEvent() { return event; }
        public String getReason() { return reason; }
    }
}
