package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code ContactImportResult}：批量导入结果（契约 required：id/created/failed）。
 *
 * <p>{@code replayed} 由幂等层填写：true 表示本次没有新建批次，返回的是同键同体的首次结果。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactImportResultDto {

    private String id;
    private int created;
    private int failed;
    private String status;
    private Boolean replayed;

    public ContactImportResultDto() {
    }

    public ContactImportResultDto(String id, int created, int failed, String status, Boolean replayed) {
        this.id = id;
        this.created = created;
        this.failed = failed;
        this.status = status;
        this.replayed = replayed;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public int getCreated() {
        return created;
    }

    public void setCreated(int created) {
        this.created = created;
    }

    public int getFailed() {
        return failed;
    }

    public void setFailed(int failed) {
        this.failed = failed;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Boolean getReplayed() {
        return replayed;
    }

    public void setReplayed(Boolean replayed) {
        this.replayed = replayed;
    }

    /** 重放标记：幂等层在返回已存结果后调用，确保调用方看到 {@code replayed:true}。 */
    public ContactImportResultDto asReplay() {
        return new ContactImportResultDto(id, created, failed, status, Boolean.TRUE);
    }
}
