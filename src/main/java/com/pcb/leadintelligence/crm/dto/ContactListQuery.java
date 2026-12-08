package com.pcb.leadintelligence.crm.dto;

/**
 * 联系人列表查询条件（契约 {@code GET /api/v1/contacts} 的 query 参数）。
 *
 * <p>空字符串参数一律视为未传（D-M1-17）；{@code archived} 缺省 = 只看未归档，
 * {@code "1"}/{@code "true"} = 只看归档（契约 {@code ArchivedParam} 枚举 {@code ['0','1']}，
 * 同时兼容布尔写法）。
 */
public class ContactListQuery {

    private Integer page;
    private Integer size;
    private String sort;
    private String keyword;
    private String companyId;
    private String jobTitle;
    private String status;
    private String source;
    private String contactability;
    private String archived;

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
        this.keyword = keyword;
    }

    public String getCompanyId() {
        return companyId;
    }

    public void setCompanyId(String companyId) {
        this.companyId = companyId;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public void setJobTitle(String jobTitle) {
        this.jobTitle = jobTitle;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getContactability() {
        return contactability;
    }

    public void setContactability(String contactability) {
        this.contactability = contactability;
    }

    public String getArchived() {
        return archived;
    }

    public void setArchived(String archived) {
        this.archived = archived;
    }
}
