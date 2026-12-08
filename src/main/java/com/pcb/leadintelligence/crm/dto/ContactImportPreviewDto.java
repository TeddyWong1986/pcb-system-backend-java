package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code ContactImportPreview}：CSV 预检结果（不落库）。
 *
 * <p>契约 required 全 5 字段：{@code rows}（数据行总数）、{@code create}（可创建行数）、
 * {@code invalid}（**逐行问题数组**，{@code ContactImportIssue[]}）、{@code warnings}（字符串数组）、
 * {@code sample}（样例）。注意 {@code invalid} 是数组而非计数——不可创建行数由
 * {@code rows - create} 推出，前端据 {@code invalid.length} 展示明细。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactImportPreviewDto {

    private final int rows;
    private final int create;
    private final List<ContactImportIssueDto> invalid;
    private final List<String> warnings;
    private final List<ContactImportSampleDto> sample;

    public ContactImportPreviewDto(int rows, int create, List<ContactImportIssueDto> invalid,
                                   List<String> warnings, List<ContactImportSampleDto> sample) {
        this.rows = rows;
        this.create = create;
        this.invalid = invalid == null ? List.of() : List.copyOf(invalid);
        this.warnings = warnings == null ? List.of() : List.copyOf(warnings);
        this.sample = sample == null ? List.of() : List.copyOf(sample);
    }

    public int getRows() {
        return rows;
    }

    public int getCreate() {
        return create;
    }

    public List<ContactImportIssueDto> getInvalid() {
        return invalid;
    }

    public List<String> getWarnings() {
        return warnings;
    }

    public List<ContactImportSampleDto> getSample() {
        return sample;
    }
}
