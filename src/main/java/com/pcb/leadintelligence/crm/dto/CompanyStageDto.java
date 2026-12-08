package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.crm.domain.LeadEnums;

/**
 * {@code CompanyStage}：由 {@code leadStatus} 经冻结映射（TBD-18 / D-M1-28）得到。
 *
 * <p>{@code reached} 为 {@code null} 表示不在主路径上（{@code offPath} 有值）；
 * 两者同时为 {@code null} 表示状态未映射到主路径（当前枚举下不会出现）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyStageDto {

    private java.util.List<String> stages = LeadEnums.STAGES;
    /** 已到达阶段的下标；null = 不在主路径上（契约 CompanyStage.reached：integer, minimum 0）。 */
    private Integer reached;
    private String offPath;
    private String mapping = LeadEnums.mappingNote();

    public CompanyStageDto(Integer reached, String offPath) {
        this.reached = reached;
        this.offPath = offPath;
    }

    public java.util.List<String> getStages() {
        return stages;
    }

    public Integer getReached() {
        return reached;
    }

    public String getOffPath() {
        return offPath;
    }

    public String getMapping() {
        return mapping;
    }
}
