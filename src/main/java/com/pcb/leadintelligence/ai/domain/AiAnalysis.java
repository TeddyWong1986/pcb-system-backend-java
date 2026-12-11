package com.pcb.leadintelligence.ai.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code ai_analyses}：公司分析与线索评分的持久结果（J21 API-15.02）。
 *
 * <p>同一张表承载两种 {@code type}：字段完全相同，差别只在调用入口（analyze / score）。
 * 分数与证据都以 JSONB 保存原始结构，等级应用（{@code apply-grade}）必须回读这条记录，
 * 不允许前端把「建议等级」直接写进公司。
 */
@TableName("ai_analyses")
public class AiAnalysis {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String analysisRef;

    private Long ownerId;

    private Long companyId;

    private String type;

    private String result;

    private String score;

    private String confidence;

    private String suggestedGrade;

    private String inputs;

    private String model;

    private String promptVersion;

    private Long runId;

    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAnalysisRef() {
        return analysisRef;
    }

    public void setAnalysisRef(String analysisRef) {
        this.analysisRef = analysisRef;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public void setCompanyId(Long companyId) {
        this.companyId = companyId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public String getScore() {
        return score;
    }

    public void setScore(String score) {
        this.score = score;
    }

    public String getConfidence() {
        return confidence;
    }

    public void setConfidence(String confidence) {
        this.confidence = confidence;
    }

    public String getSuggestedGrade() {
        return suggestedGrade;
    }

    public void setSuggestedGrade(String suggestedGrade) {
        this.suggestedGrade = suggestedGrade;
    }

    public String getInputs() {
        return inputs;
    }

    public void setInputs(String inputs) {
        this.inputs = inputs;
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

    public Long getRunId() {
        return runId;
    }

    public void setRunId(Long runId) {
        this.runId = runId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
