package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyArchiveResult}：归档结果 + 因归档被停止的跟进行数（M1 固定 0）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyArchiveResultDto {

    private String id;
    private int stoppedTasks;

    public CompanyArchiveResultDto(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public int getStoppedTasks() {
        return stoppedTasks;
    }
}
