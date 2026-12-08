package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code ContactImportIssue}：一行 CSV 的校验问题（row 为 1 基数据行号，不含表头）。 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactImportIssueDto {

    private final int row;
    private final String message;

    public ContactImportIssueDto(int row, String message) {
        this.row = row;
        this.message = message;
    }

    public int getRow() {
        return row;
    }

    public String getMessage() {
        return message;
    }
}
