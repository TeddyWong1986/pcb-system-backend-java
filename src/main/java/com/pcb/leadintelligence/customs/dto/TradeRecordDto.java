package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * {@code TradeRecordDto}：交易行 DTO（契约 TradeRecordRow）。
 *
 * <p>空值语义：{@code quantity}/{@code weight}/{@code value}/{@code currency} 为 {@code null}
 * 表示供应商未提供——不以 0 冒充未知（DATA-SOURCE §5）。
 * {@code companyId} 可空：企业关联不只看名字，歧义保留未匹配。
 * {@code linkedAt}/{@code importedAt} 为 epoch 毫秒（与 Vue Mock 一致）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeRecordDto {

    private String id;
    private String importer;
    private String exporter;
    private String hsCode;
    private String hsVersion;
    private String description;
    private String pcbRelevance;
    private String shipmentDate;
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
    private String companyName;
    private boolean companyArchived;
    private String linkedBy;
    private Long linkedAt;
    private Long importedAt;
    private String importId;

    public static TradeRecordDto from(com.pcb.leadintelligence.customs.domain.TradeRecord r,
                                       String companyName, boolean companyArchived) {
        TradeRecordDto dto = new TradeRecordDto();
        dto.id = r.getId() == null ? null : r.getId().toString();
        dto.importer = r.getImporter();
        dto.exporter = r.getExporter();
        dto.hsCode = r.getHsCode();
        dto.hsVersion = r.getHsVersion();
        dto.description = r.getDescription();
        dto.pcbRelevance = r.getPcbRelevance();
        dto.shipmentDate = r.getShipmentDate() == null ? null : r.getShipmentDate().toString();
        dto.quantity = r.getQuantity();
        dto.quantityUnit = r.getQuantityUnit();
        dto.weight = r.getWeight();
        dto.weightUnit = r.getWeightUnit();
        dto.value = r.getValue();
        dto.currency = r.getCurrency();
        dto.originCountry = r.getOriginCountry();
        dto.destinationCountry = r.getDestinationCountry();
        dto.provider = r.getProvider();
        dto.sourceRecordId = r.getSourceRecordId();
        dto.companyId = r.getCompanyId();
        dto.companyName = companyName;
        dto.companyArchived = companyArchived;
        dto.linkedBy = r.getLinkedBy();
        dto.linkedAt = r.getLinkedAt() == null ? null : r.getLinkedAt().toInstant().toEpochMilli();
        dto.importedAt = r.getImportedAt() == null ? null : r.getImportedAt().toInstant().toEpochMilli();
        dto.importId = r.getImportId() == null ? null : r.getImportId().toString();
        return dto;
    }

    /** 子类（详情 DTO）复制行字段；父类字段保持私有，只暴露这一个受控入口。 */
    protected void copyFrom(TradeRecordDto row) {
        if (row == null) {
            return;
        }
        this.id = row.id;
        this.importer = row.importer;
        this.exporter = row.exporter;
        this.hsCode = row.hsCode;
        this.hsVersion = row.hsVersion;
        this.description = row.description;
        this.pcbRelevance = row.pcbRelevance;
        this.shipmentDate = row.shipmentDate;
        this.quantity = row.quantity;
        this.quantityUnit = row.quantityUnit;
        this.weight = row.weight;
        this.weightUnit = row.weightUnit;
        this.value = row.value;
        this.currency = row.currency;
        this.originCountry = row.originCountry;
        this.destinationCountry = row.destinationCountry;
        this.provider = row.provider;
        this.sourceRecordId = row.sourceRecordId;
        this.companyId = row.companyId;
        this.companyName = row.companyName;
        this.companyArchived = row.companyArchived;
        this.linkedBy = row.linkedBy;
        this.linkedAt = row.linkedAt;
        this.importedAt = row.importedAt;
        this.importId = row.importId;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getImporter() { return importer; }
    public void setImporter(String importer) { this.importer = importer; }
    public String getExporter() { return exporter; }
    public void setExporter(String exporter) { this.exporter = exporter; }
    public String getHsCode() { return hsCode; }
    public void setHsCode(String hsCode) { this.hsCode = hsCode; }
    public String getHsVersion() { return hsVersion; }
    public void setHsVersion(String hsVersion) { this.hsVersion = hsVersion; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getPcbRelevance() { return pcbRelevance; }
    public void setPcbRelevance(String pcbRelevance) { this.pcbRelevance = pcbRelevance; }
    public String getShipmentDate() { return shipmentDate; }
    public void setShipmentDate(String shipmentDate) { this.shipmentDate = shipmentDate; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal quantity) { this.quantity = quantity; }
    public String getQuantityUnit() { return quantityUnit; }
    public void setQuantityUnit(String quantityUnit) { this.quantityUnit = quantityUnit; }
    public BigDecimal getWeight() { return weight; }
    public void setWeight(BigDecimal weight) { this.weight = weight; }
    public String getWeightUnit() { return weightUnit; }
    public void setWeightUnit(String weightUnit) { this.weightUnit = weightUnit; }
    public BigDecimal getValue() { return value; }
    public void setValue(BigDecimal value) { this.value = value; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getOriginCountry() { return originCountry; }
    public void setOriginCountry(String originCountry) { this.originCountry = originCountry; }
    public String getDestinationCountry() { return destinationCountry; }
    public void setDestinationCountry(String destinationCountry) { this.destinationCountry = destinationCountry; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getSourceRecordId() { return sourceRecordId; }
    public void setSourceRecordId(String sourceRecordId) { this.sourceRecordId = sourceRecordId; }
    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }
    public String getCompanyName() { return companyName; }
    public void setCompanyName(String companyName) { this.companyName = companyName; }
    public boolean isCompanyArchived() { return companyArchived; }
    public void setCompanyArchived(boolean companyArchived) { this.companyArchived = companyArchived; }
    public String getLinkedBy() { return linkedBy; }
    public void setLinkedBy(String linkedBy) { this.linkedBy = linkedBy; }
    public Long getLinkedAt() { return linkedAt; }
    public void setLinkedAt(Long linkedAt) { this.linkedAt = linkedAt; }
    public Long getImportedAt() { return importedAt; }
    public void setImportedAt(Long importedAt) { this.importedAt = importedAt; }
    public String getImportId() { return importId; }
    public void setImportId(String importId) { this.importId = importId; }
}
