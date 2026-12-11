package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeImportResultDto {

    private String id;
    private String status;
    private int linked;
    private int unlinked;
    private int failed;
    private Boolean replayed;

    public TradeImportResultDto() {
    }

    public TradeImportResultDto(String id, String status, int linked, int unlinked, int failed, Boolean replayed) {
        this.id = id;
        this.status = status;
        this.linked = linked;
        this.unlinked = unlinked;
        this.failed = failed;
        this.replayed = replayed;
    }

    public String getId() { return id; }
    public String getStatus() { return status; }
    public int getLinked() { return linked; }
    public int getUnlinked() { return unlinked; }
    public int getFailed() { return failed; }
    public Boolean getReplayed() { return replayed; }

    public TradeImportResultDto asReplay() {
        return new TradeImportResultDto(id, status, linked, unlinked, failed, Boolean.TRUE);
    }
}
