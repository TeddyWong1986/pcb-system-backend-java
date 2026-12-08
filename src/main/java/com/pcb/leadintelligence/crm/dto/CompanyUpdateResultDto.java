package com.pcb.leadintelligence.crm.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code CompanyUpdateResult} = 完整详情 + 变更清单 + 因状态/归档被停止的跟进行数。
 *
 * <p>{@code stopped} 在 M1 固定为 0：跟进行在 M3 才落表，这里不编造数字。
 */
public class CompanyUpdateResultDto extends CompanyDetailDto {

    private List<CompanyRowChangeDto> changes = new ArrayList<>();
    private int stopped = 0;
    private String stopState;

    public CompanyUpdateResultDto(CompanyDetailDto detail, List<CompanyRowChangeDto> changes) {
        super(detail.getRow(), detail.getStage());
        this.changes = changes == null ? new ArrayList<>() : changes;
    }

    public List<CompanyRowChangeDto> getChanges() {
        return changes;
    }

    public int getStopped() {
        return stopped;
    }

    public String getStopState() {
        return stopState;
    }
}
