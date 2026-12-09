package com.pcb.leadintelligence.leadgen.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.pcb.leadintelligence.platform.persistence.JsonbTextTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;

/**
 * {@code searches} 持久化实体（J11，API-07.02）。
 *
 * <p>一个搜索记录下每个已启用来源一条采集子任务（{@code crawl_tasks.search_id} 外键）。
 * {@code status} 列保存最近一次推导值；读取时仍按子任务重算（终态聚合规则见
 * SearchService），列只是给历史列表排序/过滤用的快照。
 *
 * <p>{@code idempotencyKey} 在 Owner 范围内唯一（{@code uk_searches_owner_idem}）：
 * 同一键重放直接命中已有搜索，不产生第二条搜索，也不重跑采集。
 */
@TableName(value = "searches", autoResultMap = true)
public class Search {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;

    private String keyword;

    private String countryCode;

    private String region;

    private String industry;

    private String product;

    private String companyType;

    private Integer resultLimit;

    /** {websiteRequired, emailRequired}（JSONB 文本）。 */
    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String filters;

    /** 本次搜索选择的数据源（JSONB 文本，来源 ID/代码数组）。 */
    @TableField(typeHandler = JsonbTextTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String sources;

    private String status;

    private Integer resultCount;

    private String idempotencyKey;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getIndustry() {
        return industry;
    }

    public void setIndustry(String industry) {
        this.industry = industry;
    }

    public String getProduct() {
        return product;
    }

    public void setProduct(String product) {
        this.product = product;
    }

    public String getCompanyType() {
        return companyType;
    }

    public void setCompanyType(String companyType) {
        this.companyType = companyType;
    }

    public Integer getResultLimit() {
        return resultLimit;
    }

    public void setResultLimit(Integer resultLimit) {
        this.resultLimit = resultLimit;
    }

    public String getFilters() {
        return filters;
    }

    public void setFilters(String filters) {
        this.filters = filters;
    }

    public String getSources() {
        return sources;
    }

    public void setSources(String sources) {
        this.sources = sources;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getResultCount() {
        return resultCount;
    }

    public void setResultCount(Integer resultCount) {
        this.resultCount = resultCount;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
