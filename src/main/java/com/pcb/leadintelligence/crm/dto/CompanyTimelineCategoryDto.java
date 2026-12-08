package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyTimelineCategory}：时间线分类汇总（按 category 计数）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyTimelineCategoryDto {

    private String key;
    private String label;
    private long count;

    public CompanyTimelineCategoryDto(String key, String label, long count) {
        this.key = key;
        this.label = label;
        this.count = count;
    }

    public String getKey() {
        return key;
    }

    public String getLabel() {
        return label;
    }

    public long getCount() {
        return count;
    }
}
