package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyArchivePayload}：归档原因（可选，最长 500 字）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyArchivePayload {

    @jakarta.validation.constraints.Size(max = 500)
    private String reason;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
