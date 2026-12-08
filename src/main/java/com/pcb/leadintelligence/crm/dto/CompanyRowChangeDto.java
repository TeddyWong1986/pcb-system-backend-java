package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyRowChange}：一次字段变更的前后值。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyRowChangeDto {

    private String field;
    private Object before;
    private Object after;

    public CompanyRowChangeDto(String field, Object before, Object after) {
        this.field = field;
        this.before = before;
        this.after = after;
    }

    public String getField() {
        return field;
    }

    public Object getBefore() {
        return before;
    }

    public Object getAfter() {
        return after;
    }
}
