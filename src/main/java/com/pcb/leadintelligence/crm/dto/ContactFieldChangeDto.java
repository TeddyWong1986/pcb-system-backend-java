package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code ContactFieldChange}：一次更新中被实际改动的字段（before/after 可为 null）。
 *
 * <p>只有真正变化的字段才出现在 {@code changes} 里：前端用它渲染「谁在什么时候改了什么」，
 * 把未变化的字段也塞进去会让审计噪音淹没真正的改动。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactFieldChangeDto {

    private final String field;
    private final Object before;
    private final Object after;

    public ContactFieldChangeDto(String field, Object before, Object after) {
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
