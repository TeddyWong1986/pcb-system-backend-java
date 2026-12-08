package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * {@code CompanyDetail} = 列表行 + {@code stage}（契约 allOf）。
 *
 * <p>用 {@link JsonUnwrapped} 展平 {@code row}，让 JSON 形状与契约一致（行字段平铺 + stage），
 * 同时避免「继承字段但从不赋值」这类只在序列化时才暴露的空值陷阱。
 */
public class CompanyDetailDto {

    @JsonUnwrapped
    private final CompanyRowDto row;
    private CompanyStageDto stage;

    public CompanyDetailDto(CompanyRowDto row, CompanyStageDto stage) {
        this.row = row;
        this.stage = stage;
    }

    public CompanyRowDto getRow() {
        return row;
    }

    public CompanyStageDto getStage() {
        return stage;
    }
}
