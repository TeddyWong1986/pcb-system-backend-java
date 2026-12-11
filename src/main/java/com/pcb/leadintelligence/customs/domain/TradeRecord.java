package com.pcb.leadintelligence.customs.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * {@code trade_records} 持久化实体（J20 / API-09）。
 *
 * <p>空值语义：{@code quantity}/{@code weight}/{@code value}/{@code currency} 为 {@code null}
 * 表示供应商未提供——不以 0 冒充未知（DATA-SOURCE §5，Q-15）。
 * {@code companyId} 可空：企业关联不只看名字，歧义保留未匹配。
 */
@TableName("trade_records")
public class TradeRecord {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long ownerId;
    private String importer;
    private String importerDomain;
    private String exporter;
    private String hsCode;
    private String hsVersion;
    private String description;
    private String pcbRelevance;
    private LocalDate shipmentDate;
    private BigDecimal quantity;
    private String quantityUnit;
    private BigDecimal weight;
    private String weightUnit;
    private BigDecimal value;
    private String currency;
    private String originCountry;
    private String destinationCountry;
    private String provider;
    private String sourceRecordId;
    private Long companyId;
    private String linkedBy;
    private OffsetDateTime linkedAt;
    private OffsetDateTime importedAt;
    private Long importId;

    @TableField(exist = false)
    private String companyName;

    @TableField(exist = false)
    private Boolean companyArchived;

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

    public String getImporter() {
        return importer;
    }

    public void setImporter(String importer) {
        this.importer = importer;
    }

    public String getImporterDomain() {
        return importerDomain;
    }

    public void setImporterDomain(String importerDomain) {
        this.importerDomain = importerDomain;
    }

    public String getExporter() {
        return exporter;
    }

    public void setExporter(String exporter) {
        this.exporter = exporter;
    }

    public String getHsCode() {
        return hsCode;
    }

    public void setHsCode(String hsCode) {
        this.hsCode = hsCode;
    }

    public String getHsVersion() {
        return hsVersion;
    }

    public void setHsVersion(String hsVersion) {
        this.hsVersion = hsVersion;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getPcbRelevance() {
        return pcbRelevance;
    }

    public void setPcbRelevance(String pcbRelevance) {
        this.pcbRelevance = pcbRelevance;
    }

    public LocalDate getShipmentDate() {
        return shipmentDate;
    }

    public void setShipmentDate(LocalDate shipmentDate) {
        this.shipmentDate = shipmentDate;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
    }

    public String getQuantityUnit() {
        return quantityUnit;
    }

    public void setQuantityUnit(String quantityUnit) {
        this.quantityUnit = quantityUnit;
    }

    public BigDecimal getWeight() {
        return weight;
    }

    public void setWeight(BigDecimal weight) {
        this.weight = weight;
    }

    public String getWeightUnit() {
        return weightUnit;
    }

    public void setWeightUnit(String weightUnit) {
        this.weightUnit = weightUnit;
    }

    public BigDecimal getValue() {
        return value;
    }

    public void setValue(BigDecimal value) {
        this.value = value;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getOriginCountry() {
        return originCountry;
    }

    public void setOriginCountry(String originCountry) {
        this.originCountry = originCountry;
    }

    public String getDestinationCountry() {
        return destinationCountry;
    }

    public void setDestinationCountry(String destinationCountry) {
        this.destinationCountry = destinationCountry;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getSourceRecordId() {
        return sourceRecordId;
    }

    public void setSourceRecordId(String sourceRecordId) {
        this.sourceRecordId = sourceRecordId;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public String getLinkedBy() {
        return linkedBy;
    }

    public void setLinkedBy(String linkedBy) {
        this.linkedBy = linkedBy;
    }

    public OffsetDateTime getLinkedAt() {
        return linkedAt;
    }

    public void setLinkedAt(OffsetDateTime linkedAt) {
        this.linkedAt = linkedAt;
    }

    public OffsetDateTime getImportedAt() {
        return importedAt;
    }

    public void setImportedAt(OffsetDateTime importedAt) {
        this.importedAt = importedAt;
    }

    public Long getImportId() {
        return importId;
    }

    public void setImportId(Long importId) {
        this.importId = importId;
    }

    public String getCompanyName() {
        return companyName;
    }

    public Boolean getCompanyArchived() {
        return companyArchived;
    }
}
