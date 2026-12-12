package com.pcb.leadintelligence.sales.dto;

import java.math.BigDecimal;

/**
 * 销售写请求体（J22），字段名与 {@code front-vue/src/api/modules/sales.ts} 一致。
 *
 * <p>更新语义按「页面实际发送的形状」定：
 * <ul>
 *   <li>商机 / 报价编辑表单每次都发送完整的可编辑字段 → 空值即清空（{@code note: null} 清备注）；</li>
 *   <li>RFQ 编辑表单发送完整规格，而状态快捷操作只发 {@code {status, reason}} →
 *       服务层用 {@code product == null && status != null} 判断这是「纯状态迁移」，
 *       不把未提供的规格字段当成清空。</li>
 * </ul>
 *
 * <p>{@code version} 为乐观锁期望值：传了且与库中不一致返回 {@code 409 STALE_VERSION}；
 * 不传则按当前版本执行（兼容早期的页面缓存）。
 */
public final class SalesPayloads {

    private SalesPayloads() {
    }

    /** PCB 规格；未知字段保持 null，不补默认值。 */
    public record PcbSpecPayload(Integer layers, String material, String thickness, String copper,
                                 String finish, String size, String minTrace) {
    }

    // ------------------------------------------------------------------ 商机

    public record OpportunityCreatePayload(String companyId, String contactId, String name,
                                           BigDecimal value, String currency,
                                           String expectedCloseDate, String stage) {
    }

    // ------------------------------------------------------------------ RFQ

    public record RfqCreatePayload(String companyId, String contactId, String opportunityId,
                                   String product, PcbSpecPayload spec, Integer quantity,
                                   String deliveryDate, Boolean createOpportunity, Long sourceEmailId,
                                   String note) {
    }

    public record RfqUpdatePayload(Long version, String product, PcbSpecPayload spec, Integer quantity,
                                   String deliveryDate, String note, String status, String reason) {
    }

    // ------------------------------------------------------------------ 报价

    public record QuotationCreatePayload(String companyId, String rfqId, String opportunityId,
                                         String product, Integer quantity, BigDecimal unitPrice,
                                         String currency, String validUntil, Long jobId, String note) {
    }

    public record QuotationUpdatePayload(Long version, String companyId, String rfqId,
                                         String opportunityId, String product, Integer quantity,
                                         BigDecimal unitPrice, String currency, String validUntil,
                                         String note) {
    }

    /** {@code POST /quotations/{id}/status}。 */
    public record QuotationStatusPayload(String status, Long jobId, String note, Long version) {
    }
}
