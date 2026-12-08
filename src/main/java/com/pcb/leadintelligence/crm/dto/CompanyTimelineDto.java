package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code CompanyTimeline}：时间线（records 时间降序，空为 []）+ 分类计数 + 阶段。
 *
 * <p>M1 的时间线来源只有审计表（CRM 来源）与来源记录（CRM/CSV/MANUAL 事件），
 * TRADE/EMAIL/FOLLOWUP/AI/SALES 分类在 M2–M4 接入后才有数据。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyTimelineDto {

    private List<CompanyTimelineEventDto> records = new ArrayList<>();
    private List<CompanyTimelineCategoryDto> categories = new ArrayList<>();
    private CompanyStageDto stage;

    public CompanyTimelineDto(List<CompanyTimelineEventDto> records,
                              List<CompanyTimelineCategoryDto> categories,
                              CompanyStageDto stage) {
        this.records = records == null ? new ArrayList<>() : records;
        this.categories = categories == null ? new ArrayList<>() : categories;
        this.stage = stage;
    }

    public List<CompanyTimelineEventDto> getRecords() {
        return records;
    }

    public List<CompanyTimelineCategoryDto> getCategories() {
        return categories;
    }

    public CompanyStageDto getStage() {
        return stage;
    }
}
