package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeImportIssueDto {

    private int row;
    private String message;

    public TradeImportIssueDto() {
    }

    public TradeImportIssueDto(int row, String message) {
        this.row = row;
        this.message = message;
    }

    public int getRow() { return row; }
    public String getMessage() { return message; }
}
