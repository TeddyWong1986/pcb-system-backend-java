package com.pcb.leadintelligence.customs.dto;

import jakarta.validation.constraints.NotNull;

import java.util.Objects;

/**
 * {@code TradeLinkPayload}：关联/取消关联请求体。
 *
 * <p>{@code companyId} 为 {@code null} 表示取消关联；关联必须提供 reason（证据），
 * 不允许按名字自动关联（DATA-SOURCE §10）。
 */
public class TradeLinkPayload {

    private Long companyId;

    @NotNull
    private String reason;

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TradeLinkPayload that)) return false;
        return Objects.equals(companyId, that.companyId) && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(companyId, reason);
    }
}
