package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code CompanyCompanyListQuery}：公司列表查询条件（契约 query 参数）。
 *
 * <p>空字符串参数视为未传（契约要求）；{@code archived} 三态：缺省=按 state 过滤，
 * {@code true}=只看归档，{@code false}=只看未归档。
 */
public class CompanyListQuery {

    private Integer page;
    private Integer size;
    private String sort;
    private String keyword;
    private String country;
    private String industry;
    private String companyType;
    private String grade;
    private String status;
    private String source;
    private Boolean archived;

    public Integer getPage() {
        return page;
    }

    public void setPage(Integer page) {
        this.page = page;
    }

    public Integer getSize() {
        return size;
    }

    public void setSize(Integer size) {
        this.size = size;
    }

    public String getSort() {
        return sort;
    }

    public void setSort(String sort) {
        this.sort = sort;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = blankToNull(keyword);
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = blankToNull(country);
    }

    public String getIndustry() {
        return industry;
    }

    public void setIndustry(String industry) {
        this.industry = blankToNull(industry);
    }

    public String getCompanyType() {
        return companyType;
    }

    public void setCompanyType(String companyType) {
        this.companyType = blankToNull(companyType);
    }

    public String getGrade() {
        return grade;
    }

    public void setGrade(String grade) {
        this.grade = blankToNull(grade);
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = blankToNull(status);
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = blankToNull(source);
    }

    public Boolean getArchived() {
        return archived;
    }

    public void setArchived(Boolean archived) {
        this.archived = archived;
    }

    /** 契约：空字符串参数视为未传。 */
    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
