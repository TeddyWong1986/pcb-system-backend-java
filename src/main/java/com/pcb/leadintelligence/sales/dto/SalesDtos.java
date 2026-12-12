package com.pcb.leadintelligence.sales.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 销售模块 DTO（J22）。
 *
 * <p>字段名与 {@code front-vue/src/types/index.ts} 的 Sales 段落逐一对齐：
 * <ul>
 *   <li>商机/RFQ/报价的 {@code id} 是业务编号（{@code OPP-0001} / {@code RFQ-2026-0001} /
 *       {@code QT-2026-0001}），不是数据库 BIGINT —— 前端直接把 id 当路径参数和显示文本；</li>
 *   <li>{@code companyId} / {@code sourceEmailId} / {@code jobId} 是雪花 BIGINT，按<b>字符串</b>
 *       输出（契约 V4「ID 全链路支持超过 JavaScript 安全整数范围」）；</li>
 *   <li>时间同时存在两种口径：{@code createdAt/at/receivedAt} 用 epoch 毫秒（Vue dayjs 直接消费），
 *       日期字段用 {@code YYYY-MM-DD} 字符串（不做时区换算）。</li>
 * </ul>
 *
 * <p>金额一律 {@link BigDecimal}，未知估值用 {@code null}（前端显示「未估价」，绝不按 0 参与汇总）。
 */
public final class SalesDtos {

    private SalesDtos() {
    }

    // ------------------------------------------------------------------ 公共

    /** 时间线事件（Vue {@code SalesEvent}：at 为 epoch 毫秒）。 */
    public record SalesEventView(long at, String event, String detail, String by) {
    }

    /** PCB 规格（未知字段保持 null）。 */
    public record PcbSpecView(Integer layers, String material, String thickness, String copper,
                              String finish, String size, String minTrace) {

        public static PcbSpecView empty() {
            return new PcbSpecView(null, null, null, null, null, null, null);
        }

        /** 「4L · FR4 · 1.6mm …」——只拼接已知字段，未知不出现在文本里。 */
        public String text() {
            List<String> parts = new ArrayList<>();
            if (layers != null) {
                parts.add(layers + "L");
            }
            add(parts, material);
            add(parts, thickness);
            add(parts, copper);
            add(parts, finish);
            add(parts, size);
            add(parts, minTrace);
            return String.join(" · ", parts);
        }

        private static void add(List<String> parts, String value) {
            if (value != null && !value.isBlank()) {
                parts.add(value);
            }
        }
    }

    // ------------------------------------------------------------------ 商机

    /** 商机公共字段（列表与详情共用，详情在此基础上追加子列表）。 */
    public static class OppBase {

        private final String id;
        private final String companyId;
        private final String contactId;
        private final String name;
        private final BigDecimal value;
        private final String currency;
        private final String stage;
        private final String stageLabel;
        private final String expectedCloseDate;
        private final long createdAt;
        private final long updatedAt;
        private final Long closedAt;
        private final String lostReason;
        private final long version;
        private final String companyName;
        private final boolean companyArchived;
        private final String grade;
        private final String countryCode;
        private final String leadStatus;
        private final String contactName;
        private final Long lastActivityAt;
        private final long rfqs;
        private final long quotes;

        @SuppressWarnings("checkstyle:ParameterNumber")
        protected OppBase(String id, String companyId, String contactId, String name, BigDecimal value,
                          String currency, String stage, String stageLabel, String expectedCloseDate,
                          long createdAt, long updatedAt, Long closedAt, String lostReason, long version,
                          String companyName, boolean companyArchived, String grade, String countryCode,
                          String leadStatus, String contactName, Long lastActivityAt, long rfqs, long quotes) {
            this.id = id;
            this.companyId = companyId;
            this.contactId = contactId;
            this.name = name;
            this.value = value;
            this.currency = currency;
            this.stage = stage;
            this.stageLabel = stageLabel;
            this.expectedCloseDate = expectedCloseDate;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
            this.closedAt = closedAt;
            this.lostReason = lostReason;
            this.version = version;
            this.companyName = companyName;
            this.companyArchived = companyArchived;
            this.grade = grade;
            this.countryCode = countryCode;
            this.leadStatus = leadStatus;
            this.contactName = contactName;
            this.lastActivityAt = lastActivityAt;
            this.rfqs = rfqs;
            this.quotes = quotes;
        }

        public String getId() {
            return id;
        }

        public String getCompanyId() {
            return companyId;
        }

        public String getContactId() {
            return contactId;
        }

        public String getName() {
            return name;
        }

        public BigDecimal getValue() {
            return value;
        }

        public String getCurrency() {
            return currency;
        }

        public String getStage() {
            return stage;
        }

        public String getStageLabel() {
            return stageLabel;
        }

        public String getExpectedCloseDate() {
            return expectedCloseDate;
        }

        public long getCreatedAt() {
            return createdAt;
        }

        public long getUpdatedAt() {
            return updatedAt;
        }

        public Long getClosedAt() {
            return closedAt;
        }

        public String getLostReason() {
            return lostReason;
        }

        public long getVersion() {
            return version;
        }

        public String getCompanyName() {
            return companyName;
        }

        public boolean isCompanyArchived() {
            return companyArchived;
        }

        public String getGrade() {
            return grade;
        }

        public String getCountryCode() {
            return countryCode;
        }

        public String getLeadStatus() {
            return leadStatus;
        }

        public String getContactName() {
            return contactName;
        }

        public Long getLastActivityAt() {
            return lastActivityAt;
        }

        public long getRfqs() {
            return rfqs;
        }

        public long getQuotes() {
            return quotes;
        }
    }

    /** 商机列表行（Vue {@code Opportunity}）。 */
    public static final class OppView extends OppBase {

        public OppView(String id, String companyId, String contactId, String name, BigDecimal value,
                       String currency, String stage, String stageLabel, String expectedCloseDate,
                       long createdAt, long updatedAt, Long closedAt, String lostReason, long version,
                       String companyName, boolean companyArchived, String grade, String countryCode,
                       String leadStatus, String contactName, Long lastActivityAt, long rfqs, long quotes) {
            super(id, companyId, contactId, name, value, currency, stage, stageLabel, expectedCloseDate,
                    createdAt, updatedAt, closedAt, lostReason, version, companyName, companyArchived,
                    grade, countryCode, leadStatus, contactName, lastActivityAt, rfqs, quotes);
        }
    }

    /** 商机详情（Vue {@code OpportunityDetail} = 列表行 + history + rfqList + quoteList）。 */
    public static final class OppFull extends OppBase {

        private final List<SalesEventView> history;
        private final List<RfqView> rfqList;
        private final List<QuotationView> quoteList;

        public OppFull(OppBase base, List<SalesEventView> history, List<RfqView> rfqList,
                       List<QuotationView> quoteList) {
            super(base.getId(), base.getCompanyId(), base.getContactId(), base.getName(), base.getValue(),
                    base.getCurrency(), base.getStage(), base.getStageLabel(), base.getExpectedCloseDate(),
                    base.getCreatedAt(), base.getUpdatedAt(), base.getClosedAt(), base.getLostReason(),
                    base.getVersion(), base.getCompanyName(), base.isCompanyArchived(), base.getGrade(),
                    base.getCountryCode(), base.getLeadStatus(), base.getContactName(),
                    base.getLastActivityAt(), base.getRfqs(), base.getQuotes());
            this.history = history;
            this.rfqList = rfqList;
            this.quoteList = quoteList;
        }

        public List<SalesEventView> getHistory() {
            return history;
        }

        public List<RfqView> getRfqList() {
            return rfqList;
        }

        public List<QuotationView> getQuoteList() {
            return quoteList;
        }
    }

    /** 阶段统计（Vue {@code SalesStageStat}）。 */
    public record StageStat(String stage, String label, long count,
                            Map<String, BigDecimal> valueByCurrency, long unvalued) {
    }

    /** 看板列（Vue {@code OpportunitiesPage.stages[]}）。 */
    public record StageOption(String key, String label) {
    }

    /** 商机列表响应（Vue {@code OpportunitiesPage}）。 */
    public record OppPage(List<OppView> records, long total, int page, int size,
                          List<StageStat> stats, List<StageOption> stages,
                          Map<String, BigDecimal> pipelineByCurrency,
                          Map<String, BigDecimal> wonByCurrency, List<String> currencies) {
    }

    // ------------------------------------------------------------------ RFQ

    /** RFQ 列表行（Vue {@code Rfq}）。 */
    public record RfqView(String id, String companyId, String contactId, String opportunityId,
                          String product, PcbSpecView spec, String specText, int quantity,
                          String deliveryDate, String status, long receivedAt, Long sourceEmailId,
                          String note, String companyName, String contactName, String opportunityName,
                          List<String> quotes) {
    }

    /**
     * RFQ 详情响应需要「平铺」字段，不能包一层 {@code rfq}。
     *
     * <p>Vue 的 {@code RfqDetail extends Rfq}，抽屉直接读 {@code detail.status}；包一层会让所有字段
     * 变成 {@code undefined}（这是 J16 已经踩过的同类问题）。因此这里用一个显式平铺的记录类型。
     */
    public record RfqDetail(String id, String companyId, String contactId, String opportunityId,
                            String product, PcbSpecView spec, String specText, int quantity,
                            String deliveryDate, String status, long receivedAt, Long sourceEmailId,
                            String note, String companyName, String contactName, String opportunityName,
                            List<String> quotes, List<SalesEventView> history,
                            List<QuotationView> quoteList) {
    }

    /** RFQ 统计（Vue {@code RfqsPage.stats}：total + 各状态计数）。 */
    public record RfqStats(long total, long newCount, long reviewing, long quoted, long won,
                           long lost, long cancelled) {

        public Map<String, Long> asMap() {
            Map<String, Long> map = new LinkedHashMap<>();
            map.put("total", total);
            map.put("NEW", newCount);
            map.put("REVIEWING", reviewing);
            map.put("QUOTED", quoted);
            map.put("WON", won);
            map.put("LOST", lost);
            map.put("CANCELLED", cancelled);
            return map;
        }
    }

    /** RFQ 列表响应（Vue {@code RfqsPage}）。 */
    public record RfqPage(List<RfqView> records, long total, int page, int size,
                          Map<String, Long> stats, List<String> statuses) {
    }

    /** 从入站邮件预填 RFQ（Vue {@code RfqPrefill}）。 */
    public record RfqPrefill(String companyId, String companyName, String contactId,
                             String sourceEmailId, String subject, String existing,
                             String opportunityId, String product, Integer quantity,
                             PcbSpecView spec, String deliveryText, boolean rfqDetected,
                             String note, String extractedBy) {
    }

    // ------------------------------------------------------------------ 报价

    /** 报价列表行（Vue {@code Quotation}）。 */
    public record QuotationView(String id, String rfqId, String companyId, String opportunityId,
                                String product, int quantity, BigDecimal unitPrice, String currency,
                                BigDecimal totalAmount, String validUntil, String status,
                                String storedStatus, Long sentAt, Long jobId, long createdAt,
                                String note, long version, String customer) {
    }

    /** 报价详情（Vue {@code QuotationDetail}）。 */
    public record QuotationDetail(String id, String rfqId, String companyId, String opportunityId,
                                  String product, int quantity, BigDecimal unitPrice, String currency,
                                  BigDecimal totalAmount, String validUntil, String status,
                                  String storedStatus, Long sentAt, Long jobId, long createdAt,
                                  String note, long version, String customer,
                                  List<SalesEventView> history) {
    }

    /** 报价统计（Vue {@code QuotationsPage.stats}：total + 派生状态计数）。 */
    public record QuotationStats(long total, long draft, long sent, long accepted, long rejected,
                                 long expired, long cancelled) {

        public Map<String, Long> asMap() {
            Map<String, Long> map = new LinkedHashMap<>();
            map.put("total", total);
            map.put("DRAFT", draft);
            map.put("SENT", sent);
            map.put("ACCEPTED", accepted);
            map.put("REJECTED", rejected);
            map.put("EXPIRED", expired);
            map.put("CANCELLED", cancelled);
            return map;
        }
    }

    /** 报价列表响应（Vue {@code QuotationsPage}）。 */
    public record QuotationPage(List<QuotationView> records, long total, int page, int size,
                                Map<String, Long> stats, List<String> statuses,
                                Map<String, BigDecimal> openByCurrency,
                                Map<String, BigDecimal> acceptedByCurrency, List<String> currencies) {
    }

    /** 赢单建议（接受报价后由前端确认，不自动改商机）。 */
    public record WinSuggestion(String opportunityId, String stage, BigDecimal value, String currency) {
    }

    /** 报价状态变更结果（Vue {@code QuotationActionResult}）。 */
    public record QuotationActionResult(String id, String rfqId, String companyId, String opportunityId,
                                        String product, int quantity, BigDecimal unitPrice,
                                        String currency, BigDecimal totalAmount, String validUntil,
                                        String status, String storedStatus, Long sentAt, Long jobId,
                                        long createdAt, String note, long version, String customer,
                                        WinSuggestion suggest) {
    }
}
