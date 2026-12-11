package com.pcb.leadintelligence.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * AI 工作台传输对象（J21 / API-15）。
 *
 * <p>形状对齐 Vue {@code src/types/ai.ts} 与 {@code src/types/crm.ts} 的 {@code CompanyAnalysis}：
 * 字段名、枚举字面值和「未知即 null」的语义必须一致，否则页面会静默显示空值。
 */
public final class AiDtos {

    private AiDtos() {
    }

    @Schema(description = "AI 工作台元信息（工具选项、阈值、当前设置与今日用量）")
    public record Meta(List<String> emailTypes, List<String> tones, Thresholds thresholds,
                       MetaSettings settings) {
    }

    @Schema(description = "评分权重与等级阈值（TBD-16 前的实现值）")
    public record Thresholds(int A, int B, int C, int minKnown) {
    }

    @Schema(description = "当前 AI 设置快照（不含凭据；runsToday 按 Owner 时区本地零点计）")
    public record MetaSettings(String provider, String model, String dataSharing, int maxDailyRuns,
                               double temperature, String promptVersion, long runsToday) {
    }

    @Schema(description = "证据条目：kind=TRADE/URL/CONTACT；id 为可回溯引用")
    public record Evidence(String kind, String id, String text) {
    }

    @Schema(description = "分析正文（结构由服务端校验，未证实的采购事实不填入）")
    public record AnalysisResult(String businessOverview, String pcbRelevance, String pcbaRelevance,
                                 List<String> potentialProducts, List<Evidence> purchasingEvidence,
                                 String outreachAngle, List<String> missingInformation,
                                 List<Evidence> evidence) {
    }

    @Schema(description = "单个评分因子；score=null 表示数据未知（按 0 计分但不计入已知权重）")
    public record Factor(String key, String label, int weight, Integer score) {
    }

    @Schema(description = "评分：total/knownWeight 由服务端按已证实的数据重算")
    public record Score(int total, int knownWeight, List<Factor> breakdown) {
    }

    @Schema(description = "本次运行的输入摘要（run 为台账引用）")
    public record Inputs(String website, String description, String products, Integer tradeRecords,
                         String run) {
    }

    @Schema(description = "公司分析 / 线索评分结果")
    public record Analysis(String id, long companyId, long createdAt, String model, String promptVersion,
                           String type, AnalysisResult result, Score score, String confidence,
                           String suggestedGrade, List<String> reasoning, Inputs inputs,
                           List<String> validationWarnings) {
    }

    @Schema(description = "公司分析历史（按时间倒序）")
    public record AnalysisPage(List<Analysis> records, long total) {
    }

    @Schema(description = "等级应用结果；changed=false 表示公司等级本来就相同")
    public record ApplyGradeResult(boolean changed, String from, String leadGrade, String analysisId) {
    }

    @Schema(description = "评分配置（权重与阈值）")
    public record ScoringConfig(List<Weight> weights, Thresholds thresholds, String note, String provider) {
    }

    public record Weight(String key, String label, int weight) {
    }

    @Schema(description = "AI 运行台账行（status=RUNNING/COMPLETED/FAILED；errorKey 见冻结错误键）")
    public record Run(String id, String type, Long companyId, String companyName, long at, String model,
                      String promptVersion, String result, List<String> sharedFields, String status,
                      String errorKey, String requestId, Long durationMs) {
    }

    @Schema(description = "运行台账分页（附当前设置，供工作台顶部显示额度）")
    public record RunPage(List<Run> records, long total, int page, int size, MetaSettings settings) {
    }

    @Schema(description = "个性化依据：text 为可见事实，ref 为可点击回溯路径")
    public record DraftEvidence(String text, String source, String ref) {
    }

    @Schema(description = "AI 邮件草稿（只是建议，发送仍需预览 + 人工审批）")
    public record Draft(String id, Long companyId, String contactId, String emailType, String tone,
                        String subject, String body, String chineseExplanation,
                        List<DraftEvidence> personalizationEvidence, List<String> warnings,
                        long createdAt, String runId) {
    }

    public record DraftPage(List<Draft> records, long total) {
    }

    @Schema(description = "回复分析（规则或供应商 JSON；未知保持未知）")
    public record ReplyAnalysis(String model, String summary, String intent, String sentiment,
                                boolean rfqDetected, Map<String, String> productRequirements,
                                String unsubscribeIntent, boolean autoReply, String recommendedResponse,
                                List<String> evidence, long createdAt, Long emailId, String run) {
    }

    public record AnalyzeRequest(String description, String products, Boolean includeTrades) {
    }

    public record GenerateRequest(Long companyId, String contactId, String product, String emailType,
                                  String tone, String background) {
    }

    public record ReplyRequest(String emailId, String text) {
    }

    public record ApplyGradeRequest(String analysisId, Boolean confirmed) {
    }
}
