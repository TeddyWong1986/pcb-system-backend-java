package com.pcb.leadintelligence.datacenter.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.datacenter.domain.ImportBatchRow;
import com.pcb.leadintelligence.datacenter.domain.NormalizedVersion;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.DuplicateCaseView;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.DuplicateDecisionView;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.DuplicateResolveRequest;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.ImportBatchProcessRequest;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.ImportBatchRowView;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.NormalizedCorrectRequest;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.NormalizedView;
import com.pcb.leadintelligence.datacenter.dto.DataCenterDtos.NormalizedVersionView;
import com.pcb.leadintelligence.datacenter.duplicate.DuplicateReviewService;
import com.pcb.leadintelligence.datacenter.importpipeline.ImportPipelineService;
import com.pcb.leadintelligence.datacenter.mapper.DuplicateDecisionMapper;
import com.pcb.leadintelligence.datacenter.mapper.ImportBatchRowMapper;
import com.pcb.leadintelligence.datacenter.mapper.NormalizedVersionMapper;
import com.pcb.leadintelligence.datacenter.normalize.NormalizationService;
import com.pcb.leadintelligence.datacenter.domain.DuplicateReviewCase;
import com.pcb.leadintelligence.leadgen.service.RawDataService;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 数据中心 API（J12，API-CONTRACT §3.2）：标准化账本、人工更正、疑似重复复核、批次行级账本。
 *
 * <p>统一导入管道（标准化 → 分类 → 去重 → 公司入库）由 {@link ImportPipelineService}
 * 执行；本控制器只做读取与人工动作编排。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "数据中心", description = "J12：标准化/人工更正/疑似重复复核/导入批次账本")
public class DataCenterController {

    private final NormalizationService normalizationService;
    private final NormalizedVersionMapper versionMapper;
    private final DuplicateReviewService duplicateReviewService;
    private final DuplicateDecisionMapper decisionMapper;
    private final ImportPipelineService pipelineService;
    private final ImportBatchRowMapper batchRowMapper;
    private final RawDataService rawDataService;
    private final ObjectMapper objectMapper;
    private final AuthenticatedOwner authenticatedOwner;

    public DataCenterController(NormalizationService normalizationService,
                                NormalizedVersionMapper versionMapper,
                                DuplicateReviewService duplicateReviewService,
                                DuplicateDecisionMapper decisionMapper,
                                ImportPipelineService pipelineService,
                                ImportBatchRowMapper batchRowMapper,
                                RawDataService rawDataService,
                                ObjectMapper objectMapper,
                                AuthenticatedOwner authenticatedOwner) {
        this.normalizationService = normalizationService;
        this.versionMapper = versionMapper;
        this.duplicateReviewService = duplicateReviewService;
        this.decisionMapper = decisionMapper;
        this.pipelineService = pipelineService;
        this.batchRowMapper = batchRowMapper;
        this.rawDataService = rawDataService;
        this.objectMapper = objectMapper;
        this.authenticatedOwner = authenticatedOwner;
    }

    // ------------------------------------------------------------------
    // 标准化账本
    // ------------------------------------------------------------------

    @GetMapping("/normalized")
    @Operation(summary = "标准化列表（raw_id 维度一行一记录，最新版本）")
    public ApiResponse<List<NormalizedView>> listNormalized(@RequestParam(defaultValue = "1") int page,
                                                            @RequestParam(defaultValue = "20") int size) {
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(0, (page - 1) * limit);
        List<NormalizedVersion> rows = versionMapper.findLatestPage(authenticatedOwner.requireOwnerId());
        return ApiResponse.success(rows.stream()
                .skip(offset)
                .limit(limit)
                .map(this::toView)
                .toList());
    }

    @GetMapping("/normalized/{rawId}")
    @Operation(summary = "标准化详情（含原始 JSON original + 全部版本 history）")
    public ApiResponse<NormalizedView> getNormalized(@PathVariable long rawId) {
        long ownerId = authenticatedOwner.requireOwnerId();
        NormalizedVersion latest = normalizationService.latest(ownerId, rawId);
        if (latest == null) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "标准化版本不存在: rawId=" + rawId);
        }
        NormalizedView view = toView(latest);
        List<NormalizedVersion> history = versionMapper.findHistory(ownerId, rawId);
        view = new NormalizedView(view.rawId(), view.version(), view.status(), view.fields(),
                view.issues(), view.changes(), view.overrides(), view.manual(), view.rules(),
                view.ruleVersion(), originalPayload(ownerId, rawId),
                history.stream().map(this::toHistoryView).toList());
        return ApiResponse.success(view);
    }

    @PostMapping("/normalized/{rawId}/correct")
    @Operation(summary = "人工更正（追加新版本，永不覆盖原始记录）")
    public ApiResponse<NormalizedView> correct(@PathVariable long rawId,
                                               @RequestBody NormalizedCorrectRequest request) {
        long ownerId = authenticatedOwner.requireOwnerId();
        NormalizedVersion corrected = normalizationService.correct(ownerId, rawId,
                request.fields(), request.issues());
        return ApiResponse.success(toView(corrected));
    }

    // ------------------------------------------------------------------
    // 疑似重复复核
    // ------------------------------------------------------------------

    @GetMapping("/duplicate-review")
    @Operation(summary = "疑似重复案件列表（owner 限定）")
    public ApiResponse<List<DuplicateCaseView>> listCases(@RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        long ownerId = authenticatedOwner.requireOwnerId();
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(0, (page - 1) * limit);
        List<DuplicateCaseView> rows = duplicateReviewService.list(ownerId, limit, offset).stream()
                .map(this::toCaseView)
                .toList();
        return ApiResponse.success(rows);
    }

    @GetMapping("/duplicate-review/{caseId}")
    @Operation(summary = "案件详情（含处置决策链）")
    public ApiResponse<DuplicateCaseView> getCase(@PathVariable long caseId) {
        long ownerId = authenticatedOwner.requireOwnerId();
        DuplicateReviewCase found = duplicateReviewService.detail(ownerId, caseId);
        return ApiResponse.success(toCaseView(found));
    }

    @PostMapping("/duplicate-review/{caseId}/resolve")
    @Operation(summary = "人工处置：keep_b / merge / skip（写 duplicate_decisions 来源回溯）")
    public ApiResponse<DuplicateCaseView> resolve(@PathVariable long caseId,
                                                 @RequestBody DuplicateResolveRequest request) {
        if (request.action() == null || request.action().isBlank()) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "action 不能为空");
        }
        long ownerId = authenticatedOwner.requireOwnerId();
        DuplicateReviewCase resolved = duplicateReviewService.resolve(ownerId, caseId,
                request.action(), null, request.note(), request.mergeFields());
        return ApiResponse.success(toCaseView(resolved));
    }

    // ------------------------------------------------------------------
    // 批次处理 + 行级账本
    // ------------------------------------------------------------------

    @PostMapping("/imports/{batchId}/process")
    @Operation(summary = "批次处理（统一管道：标准化 → 分类 → 去重 → 公司入库，返回逐行结果）")
    public ApiResponse<List<ImportBatchRowView>> processBatch(@PathVariable long batchId,
                                                              @RequestBody ImportBatchProcessRequest request) {
        long ownerId = authenticatedOwner.requireOwnerId();
        List<ImportBatchRow> rows = pipelineService.processBatch(ownerId, batchId, request.rawIds());
        return ApiResponse.success(rows.stream().map(this::toRowView).toList());
    }

    @GetMapping("/imports/{batchId}/rows")
    @Operation(summary = "批次行级账本（结果能从批次页查回）")
    public ApiResponse<List<ImportBatchRowView>> batchRows(@PathVariable long batchId) {
        long ownerId = authenticatedOwner.requireOwnerId();
        List<ImportBatchRow> rows = batchRowMapper.findByBatch(ownerId, batchId);
        if (rows.isEmpty() && batchRowMapper.countOutcomesByBatch(ownerId, batchId).isEmpty()) {
            throw new BusinessException(ErrorKey.NOT_FOUND, "导入批次行不存在: batchId=" + batchId);
        }
        return ApiResponse.success(rows.stream().map(this::toRowView).toList());
    }

    // ------------------------------------------------------------------
    // 视图组装
    // ------------------------------------------------------------------

    private NormalizedView toView(NormalizedVersion row) {
        return new NormalizedView(row.getRawId(), row.getVersion(), row.getStatus(),
                parseMap(row.getFields()), parseList(row.getIssues()), parseMap(row.getChanges()),
                parseMap(row.getOverrides()), parseList(row.getManual()), parseMap(row.getRules()),
                row.getRuleVersion(), null, null);
    }

    private NormalizedVersionView toHistoryView(NormalizedVersion row) {
        return new NormalizedVersionView(row.getVersion(), row.getStatus(),
                parseMap(row.getFields()), row.getCreatedAt());
    }

    private DuplicateCaseView toCaseView(DuplicateReviewCase row) {
        List<DuplicateDecisionView> decisions = decisionMapper.findByCase(
                row.getOwnerId(), row.getId()).stream()
                .map(d -> new DuplicateDecisionView(d.getAction(), d.getAt(), d.getNote(),
                        parseMap(d.getFields()), parseMap(d.getResult())))
                .toList();
        return new DuplicateCaseView(row.getId(), row.getType(), row.getStatus(), row.getScore(),
                row.getConfidence(), parseList(row.getEvidence()), parseMap(row.getA()),
                parseMap(row.getB()), row.getACompanyId(), row.getBRawId(), row.getBCompanyId(),
                row.getCreatedAt(), decisions);
    }

    private ImportBatchRowView toRowView(ImportBatchRow row) {
        return new ImportBatchRowView(row.getRowNo(), row.getRawId(), row.getLabel(),
                row.getOutcome(), row.getMessage(), row.getCompanyId(), row.getCaseId(),
                parseMap(row.getValues()), row.getCreatedAt());
    }

    /** JSONB 字符串 → Map（实体以 JsonbTextTypeHandler 存字符串，视图层解析）。 */
    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** JSONB 字符串 → List（issues/manual/evidence 等数组字段）。 */
    @SuppressWarnings("unchecked")
    private List<Object> parseList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            return parsed instanceof List<?> list ? (List<Object>) list : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 原始 JSON（原始记录保持可追溯，规范化永不覆盖它）。 */
    private Map<String, Object> originalPayload(long ownerId, long rawId) {
        var raw = rawDataService.get(ownerId, rawId);
        if (raw == null || raw.payload() == null) {
            return Map.of();
        }
        if (raw.payload() instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) map;
            return typed;
        }
        try {
            return objectMapper.readValue(String.valueOf(raw.payload()),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            return Map.of();
        }
    }
}
