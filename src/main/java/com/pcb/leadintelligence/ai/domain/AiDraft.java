package com.pcb.leadintelligence.ai.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * {@code ai_drafts}：AI 生成的邮件草稿（J21 API-15.03）。
 *
 * <p>草稿只是建议：它不会自动进入发信队列，用户在撰写器里编辑后仍要走 J13 的预览 +
 * 人工审批（{@code API-CONTRACT.md} §3「AI 草稿遵循普通发信审批」）。
 */
@TableName("ai_drafts")
public class AiDraft {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String draftRef;

    private Long ownerId;

    private Long companyId;

    private Long contactId;

    private String emailType;

    private String tone;

    private String subject;

    private String body;

    private String chineseExplanation;

    /** JSON 数组：每条个性化依据都带来源与引用路径。 */
    private String evidence;

    /** JSON 数组：占位符、缺联系人、受限状态等提醒。 */
    private String warnings;

    private String model;

    private Long runId;

    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDraftRef() {
        return draftRef;
    }

    public void setDraftRef(String draftRef) {
        this.draftRef = draftRef;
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

    public Long getContactId() {
        return contactId;
    }

    public void setContactId(Long contactId) {
        this.contactId = contactId;
    }

    public String getEmailType() {
        return emailType;
    }

    public void setEmailType(String emailType) {
        this.emailType = emailType;
    }

    public String getTone() {
        return tone;
    }

    public void setTone(String tone) {
        this.tone = tone;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public String getChineseExplanation() {
        return chineseExplanation;
    }

    public void setChineseExplanation(String chineseExplanation) {
        this.chineseExplanation = chineseExplanation;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public String getWarnings() {
        return warnings;
    }

    public void setWarnings(String warnings) {
        this.warnings = warnings;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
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
