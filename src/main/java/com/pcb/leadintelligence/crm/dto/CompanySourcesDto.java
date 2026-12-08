package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code CompanySources}：来源列表 + 是否种子数据 + 主来源。
 *
 * <p>{@code primary} 目前返回 {@code null}：主来源口径（多来源时取哪一条）在 M2
 * 采集任务接入前没有业务定义，不编造。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanySourcesDto {

    private List<CompanySourceRowDto> records = List.of();
    private boolean seedOnly = false;
    private PrimarySource primary;

    public CompanySourcesDto(List<CompanySourceRowDto> records) {
        this.records = records == null ? List.of() : records;
    }

    public List<CompanySourceRowDto> getRecords() {
        return records;
    }

    public boolean isSeedOnly() {
        return seedOnly;
    }

    public PrimarySource getPrimary() {
        return primary;
    }

    /** {@code primary.source} / {@code primary.label}。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class PrimarySource {

        private String source;
        private String label;

        public PrimarySource(String source, String label) {
            this.source = source;
            this.label = label;
        }

        public String getSource() {
            return source;
        }

        public String getLabel() {
            return label;
        }
    }
}
