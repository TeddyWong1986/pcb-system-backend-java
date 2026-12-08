package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code ContactStats}：联系人统计口径（与筛选条件绑定，与分页无关）。
 *
 * <p>契约 required 全 6 字段恒出现；{@code archived} 是「全部归档联系人数」，
 * 不受当前筛选影响（与公司 stats.archived 同口径）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactStatsDto {

    private final long total;
    private final long contactable;
    private final long unverified;
    private final long blocked;
    private final long noEmail;
    private final long archived;

    public ContactStatsDto(long total, long contactable, long unverified, long blocked,
                           long noEmail, long archived) {
        this.total = total;
        this.contactable = contactable;
        this.unverified = unverified;
        this.blocked = blocked;
        this.noEmail = noEmail;
        this.archived = archived;
    }

    public long getTotal() {
        return total;
    }

    public long getContactable() {
        return contactable;
    }

    public long getUnverified() {
        return unverified;
    }

    public long getBlocked() {
        return blocked;
    }

    public long getNoEmail() {
        return noEmail;
    }

    public long getArchived() {
        return archived;
    }

    /** 兼容性：契约未定义但便于内部聚合的判空工具。 */
    static List<String> emptyWarnings() {
        return List.of();
    }
}
