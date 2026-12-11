package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeImportSampleDto {

    private int row;
    private String importer;
    private String hs;
    private String date;
    private String value;
    private String link;

    public TradeImportSampleDto() {
    }

    public TradeImportSampleDto(int row, String importer, String hs, String date, String value, String link) {
        this.row = row;
        this.importer = importer;
        this.hs = hs;
        this.date = date;
        this.value = value;
        this.link = link;
    }

    public int getRow() { return row; }
    public String getImporter() { return importer; }
    public String getHs() { return hs; }
    public String getDate() { return date; }
    public String getValue() { return value; }
    public String getLink() { return link; }
}
