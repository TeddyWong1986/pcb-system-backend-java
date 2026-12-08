package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyStats}（§4.2 冻结口径）：{@code total} 与 A–D/unknown 基于当前筛选条件下
 * 未归档公司全集（与分页无关）；{@code archived} 为归档公司总数，不受筛选影响。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyStatsDto {

    private long total;
    private long a;
    private long b;
    private long c;
    private long d;
    private long unknown;
    private long archived;

    public CompanyStatsDto() {
    }

    public CompanyStatsDto(long total, long a, long b, long c, long d, long unknown, long archived) {
        this.total = total;
        this.a = a;
        this.b = b;
        this.c = c;
        this.d = d;
        this.unknown = unknown;
        this.archived = archived;
    }

    public long getTotal() {
        return total;
    }

    public long getA() {
        return a;
    }

    public long getB() {
        return b;
    }

    public long getC() {
        return c;
    }

    public long getD() {
        return d;
    }

    public long getUnknown() {
        return unknown;
    }

    public long getArchived() {
        return archived;
    }
}
