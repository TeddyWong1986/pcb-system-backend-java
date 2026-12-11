package com.pcb.leadintelligence.ai.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code ai_runs}：一次 AI 调用的运行台账（J21 API-15.02）。
 *
 * <p>它不是「结果表」：分析结果在 {@link AiAnalysis}，草稿在 {@link AiDraft}。
 * 台账记录请求 ID、外发字段、状态、失败键与耗时，用来回答「这次为什么没结果」——
 * 供应商超时、鉴权失败和未配置在 UI 上是三种不同处置，在数据上也必须是三条不同的行。
 */
@TableName("ai_runs")
public class AiRun {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String runRef;

    private Long ownerId;

    private String requestId;

    private String type;

    private String status;

    private Long companyId;

    private String companyName;

    private String model;

    private String promptVersion;

    /** JSON 数组文本；字段清单在发起前就已确定，不在失败后猜。 */
    private String sharedFields;

    private String resultSummary;

    /** JSON 文本：同步返回给调用方的结果快照（草稿正文除外）。 */
    private String resultPayload;

    private String errorKey;

    private String errorMessage;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private Long durationMs;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRunRef() {
        return runRef;
    }

    public void setRunRef(String runRef) {
        this.runRef = runRef;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public void setPromptVersion(String promptVersion) {
        this.promptVersion = promptVersion;
    }

    public String getSharedFields() {
        return sharedFields;
    }

    public void setSharedFields(String sharedFields) {
        this.sharedFields = sharedFields;
    }

    public String getResultSummary() {
        return resultSummary;
    }

    public void setResultSummary(String resultSummary) {
        this.resultSummary = resultSummary;
    }

    public String getResultPayload() {
        return resultPayload;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public String getErrorKey() {
        return errorKey;
    }

    public void setErrorKey(String errorKey) {
        this.errorKey = errorKey;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(OffsetDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(OffsetDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }
}
