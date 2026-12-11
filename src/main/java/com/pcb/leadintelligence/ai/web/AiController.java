package com.pcb.leadintelligence.ai.web;

import com.pcb.leadintelligence.ai.dto.AiDtos;
import com.pcb.leadintelligence.ai.service.AiWorkspaceService;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 工作台 HTTP 入口（J21 / API-15）。
 *
 * <p>路径与 Vue {@code src/api/modules/ai.ts} 一一对应；归属只从令牌取。
 *
 * <p>失败语义（CHG-02）：未配置 409 {@code AI_NOT_CONFIGURED}、凭据被拒 502
 * {@code AI_AUTH_FAILED}、供应商/结果非法 502 {@code AI_UPSTREAM_ERROR}、超时 504
 * {@code AI_TIMEOUT}、额度 429 {@code RATE_LIMITED}（{@code details.scope=AI_DAILY_RUNS}）。
 * 每次写操作都会在 {@code ai_runs} 留下带请求 ID 的台账，成功和失败都可追溯。
 */
@RestController
@RequestMapping("/api/v1/ai")
@Tag(name = "ai", description = "AI 工作台：公司分析、线索评分、邮件草稿、回复分析、运行台账")
public class AiController {

    private final AiWorkspaceService workspaceService;

    public AiController(AiWorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping("/meta")
    @Operation(summary = "工作台元信息：工具选项、阈值、当前设置与今日用量")
    public ApiResponse<AiDtos.Meta> meta(AuthenticatedOwner owner) {
        return ApiResponse.success(workspaceService.meta(owner.requireOwnerId()));
    }

    @PostMapping("/companies/{companyId}/analyze")
    @Operation(summary = "公司分析（同步返回 + 台账；未配置/鉴权/超时/非法结果分别返回受控错误）")
    public ApiResponse<AiDtos.Analysis> analyze(@PathVariable("companyId") String companyId,
                                                @RequestBody(required = false) AiDtos.AnalyzeRequest payload,
                                                AuthenticatedOwner owner,
                                                HttpServletRequest httpRequest) {
        return ApiResponse.success(workspaceService.analyze(owner.requireOwnerId(),
                httpRequest.getHeader("X-Request-Id"), companyId, payload, false));
    }

    @PostMapping("/companies/{companyId}/score")
    @Operation(summary = "线索评分（分数写入 lead_score；等级仍需人工 apply-grade）")
    public ApiResponse<AiDtos.Analysis> score(@PathVariable("companyId") String companyId,
                                              @RequestBody(required = false) AiDtos.AnalyzeRequest payload,
                                              AuthenticatedOwner owner,
                                              HttpServletRequest httpRequest) {
        return ApiResponse.success(workspaceService.analyze(owner.requireOwnerId(),
                httpRequest.getHeader("X-Request-Id"), companyId, payload, true));
    }

    @GetMapping("/companies/{companyId}/history")
    @Operation(summary = "公司分析/评分历史（按时间倒序）")
    public ApiResponse<AiDtos.AnalysisPage> history(@PathVariable("companyId") String companyId,
                                                     @RequestParam(name = "type", required = false) String type,
                                                     @RequestParam(name = "size", required = false) Integer size,
                                                     AuthenticatedOwner owner) {
        return ApiResponse.success(workspaceService.history(owner.requireOwnerId(), companyId, type, size));
    }

    @GetMapping("/analysis/{analysisId}")
    @Operation(summary = "按引用读取分析/评分结果（跨 Owner 一律 404）")
    public ApiResponse<AiDtos.Analysis> analysis(@PathVariable("analysisId") String analysisId,
                                                  AuthenticatedOwner owner) {
        return ApiResponse.success(workspaceService.getAnalysis(owner.requireOwnerId(), analysisId));
    }

    @PostMapping("/companies/{companyId}/apply-grade")
    @Operation(summary = "人工应用 AI 建议等级（confirmed=true；写公司 + 审计）")
    public ApiResponse<AiDtos.ApplyGradeResult> applyGrade(@PathVariable("companyId") String companyId,
                                                           @RequestBody(required = false) AiDtos.ApplyGradeRequest payload,
                                                           AuthenticatedOwner owner,
                                                           HttpServletRequest httpRequest) {
        Long ownerId = owner.requireOwnerId();
        return ApiResponse.success(workspaceService.applyGrade(ownerId, owner.requireUserId(),
                httpRequest.getHeader("X-Request-Id"), companyId, payload));
    }

    @GetMapping("/scoring-config")
    @Operation(summary = "评分配置（权重与等级阈值）")
    public ApiResponse<AiDtos.ScoringConfig> scoringConfig(AuthenticatedOwner owner) {
        return ApiResponse.success(workspaceService.scoringConfig(owner.requireOwnerId()));
    }

    @GetMapping("/runs")
    @Operation(summary = "运行台账（含失败状态、错误键、请求 ID、耗时与外发字段）")
    public ApiResponse<AiDtos.RunPage> runs(@RequestParam(name = "type", required = false) String type,
                                             @RequestParam(name = "companyId", required = false) Long companyId,
                                             @RequestParam(name = "page", required = false) Integer page,
                                             @RequestParam(name = "size", required = false) Integer size,
                                             AuthenticatedOwner owner) {
        return ApiResponse.success(
                workspaceService.runs(owner.requireOwnerId(), type, companyId, page, size));
    }

    @PostMapping("/emails/generate")
    @Operation(summary = "生成个性化邮件草稿（含中文说明、个性化依据与警告；不发送）")
    public ApiResponse<AiDtos.Draft> generate(@RequestBody(required = false) AiDtos.GenerateRequest payload,
                                               AuthenticatedOwner owner,
                                               HttpServletRequest httpRequest) {
        return ApiResponse.success(workspaceService.generateEmail(owner.requireOwnerId(),
                httpRequest.getHeader("X-Request-Id"), payload));
    }

    @GetMapping("/emails/drafts")
    @Operation(summary = "最近生成的草稿（可选按公司过滤）")
    public ApiResponse<AiDtos.DraftPage> drafts(@RequestParam(name = "companyId", required = false) Long companyId,
                                                 AuthenticatedOwner owner) {
        return ApiResponse.success(workspaceService.drafts(owner.requireOwnerId(), companyId));
    }

    @PostMapping("/emails/analyze")
    @Operation(summary = "回复分析（文本或收件箱消息；退订意图始终建议抑制）")
    public ApiResponse<AiDtos.ReplyAnalysis> analyzeReply(@RequestBody(required = false) AiDtos.ReplyRequest payload,
                                                           AuthenticatedOwner owner,
                                                           HttpServletRequest httpRequest) {
        return ApiResponse.success(workspaceService.analyzeReply(owner.requireOwnerId(),
                httpRequest.getHeader("X-Request-Id"), payload));
    }
}
