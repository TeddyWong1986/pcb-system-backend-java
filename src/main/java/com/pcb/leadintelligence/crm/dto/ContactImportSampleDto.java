package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code ContactImportSample}：预检里展示的样例行（row 为 1 基数据行号）。 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactImportSampleDto {

    private final int row;
    private final String fullName;
    private final String company;
    private final String email;
    private final String jobTitle;

    public ContactImportSampleDto(int row, String fullName, String company, String email, String jobTitle) {
        this.row = row;
        this.fullName = fullName;
        this.company = company;
        this.email = email;
        this.jobTitle = jobTitle;
    }

    public int getRow() {
        return row;
    }

    public String getFullName() {
        return fullName;
    }

    public String getCompany() {
        return company;
    }

    public String getEmail() {
        return email;
    }

    public String getJobTitle() {
        return jobTitle;
    }
}
