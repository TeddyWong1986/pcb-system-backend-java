package com.pcb.leadintelligence.customs.dto;

import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.SortWhitelist;

import java.util.Locale;

/**
 * {@code TradeListQuery}：交易列表查询参数（契约 TradeRecordListQuery）。
 *
 * <p>筛选：keyword / hsCode / country / link / relevance / companyId / days；
 * 排序：shipmentDate（默认 desc）、shipmentDate asc、value desc、quantity desc、importer asc。
 */
public class TradeListQuery {

    private Integer page;
    private Integer size;
    private String sort;
    private String keyword;
    private String hsCode;
    private String country;
    private String link;
    private String relevance;
    private Long companyId;
    private Integer days;

    public void setPage(Integer page) {
        this.page = page;
    }

    public void setSize(Integer size) {
        this.size = size;
    }

    public void setSort(String sort) {
        this.sort = sort;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public void setHsCode(String hsCode) {
        this.hsCode = hsCode;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public void setLink(String link) {
        this.link = link;
    }

    public void setRelevance(String relevance) {
        this.relevance = relevance;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public void setDays(Integer days) {
        this.days = days;
    }

    public static final SortWhitelist SORT_WHITELIST =
            SortWhitelist.of("shipmentDate", "shipmentDate", "value", "quantity", "importer");

    /**
     * 解析分页与排序：未传 sort 时默认按发货日期倒序（最新交易在前），
     * 与交易列表的商业语义一致；传入 sort 时只接受白名单字段。
     */
    public PageRequest pageRequest() {
        SortWhitelist.Sort resolved = blankToNull(this.sort) == null
                ? new SortWhitelist.Sort("shipmentDate", SortWhitelist.Direction.DESC)
                : SORT_WHITELIST.parse(blankToNull(this.sort));
        return PageRequest.of(page, size, resolved);
    }

    public String keyword() {
        return blankToNull(keyword);
    }

    public String hsCode() {
        return blankToNull(hsCode);
    }

    public String country() {
        return blankToNull(country);
    }

    public String link() {
        String value = blankToNull(link);
        if (value == null) {
            return null;
        }
        String upper = value.toUpperCase(Locale.ROOT);
        if (!"LINKED".equals(upper) && !"UNLINKED".equals(upper)) {
            return null;
        }
        return upper;
    }

    public String relevance() {
        return blankToNull(relevance);
    }

    public Long companyId() {
        return companyId;
    }

    public Integer days() {
        return days;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
