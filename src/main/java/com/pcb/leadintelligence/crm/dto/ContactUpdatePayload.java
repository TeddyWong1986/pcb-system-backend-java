package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ContactUpdatePayload}：更新联系人请求体（部分字段 + 乐观锁）。
 *
 * <p>契约结构：{@code {version: <int>, fields: {<允许更新的键>: <值>}}}。
 * {@code fields} 用 {@link JsonAnySetter} 收成 Map，服务层按白名单逐键读取——
 * 这样「未提交的键不改」与「显式 null 清空」是两种可区分的语义，
 * 不需要为每个可空字段写一个三态包装。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactUpdatePayload {

    private Long version;

    private Map<String, Object> fields = new LinkedHashMap<>();

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public Map<String, Object> getFields() {
        return fields;
    }

    public void setFields(Map<String, Object> fields) {
        this.fields = fields == null ? new LinkedHashMap<>() : fields;
    }

    @JsonAnySetter
    public void putUnknownField(String name, Object value) {
        // 顶层未知键（如前端扁平提交 version 之外的字段）一并收进 fields，避免静默丢弃。
        if (!"version".equals(name) && !"fields".equals(name)) {
            fields.put(name, value);
        }
    }
}
