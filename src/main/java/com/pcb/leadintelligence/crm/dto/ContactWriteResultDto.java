package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code ContactWriteResult}：联系人写入结果 = 完整 {@code ContactRow} + 变更清单 + 非阻断提醒。
 *
 * <p>契约用 {@code allOf: [ContactRow, {changes, warnings}]} 表达「行字段 + 两个数组」，
 * Java 侧用组合 + {@code @JsonUnwrapped} 得到同样的扁平 JSON 形状。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactWriteResultDto {

    @com.fasterxml.jackson.annotation.JsonUnwrapped
    private final ContactRowDto row;

    private final java.util.List<ContactFieldChangeDto> changes;

    private final java.util.List<String> warnings;

    public ContactWriteResultDto(ContactRowDto row, java.util.List<ContactFieldChangeDto> changes,
                                 java.util.List<String> warnings) {
        this.row = row;
        this.changes = changes == null ? java.util.List.of() : java.util.List.copyOf(changes);
        this.warnings = warnings == null ? java.util.List.of() : java.util.List.copyOf(warnings);
    }

    public ContactRowDto getRow() {
        return row;
    }

    public java.util.List<ContactFieldChangeDto> getChanges() {
        return changes;
    }

    public java.util.List<String> getWarnings() {
        return warnings;
    }
}
