package com.pcb.leadintelligence.datacenter.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * 数据中心统一视图 DTO（J12，API-CONTRACT §3.2 标准化/去重/导入批次）。
 *
 * <p>原始记录（raw_data）保持可追溯：标准化详情同时返回 original（原始 JSON）
 * 与 history（全部版本），人工更正只追加版本、永不覆盖原始记录。
 */
public final class DataCenterDtos {

    private DataCenterDtos() {
    }

    /** 标准化详情视图（GET /normalized/{rawId}）。 */
    public record NormalizedView(long rawId, int version, String status,
                                 Map<String, Object> fields, List<Object> issues,
                                 Map<String, Object> changes, Map<String, Object> overrides,
                                 List<Object> manual, Map<String, Object> rules,
                                 String ruleVersion, Map<String, Object> original,
                                 List<NormalizedVersionView> history) {
    }

    /** 版本条目（history）。 */
    public record NormalizedVersionView(int version, String status,
                                        Map<String, Object> fields, OffsetDateTime createdAt) {
    }

    /** 人工更正请求（POST /normalized/{rawId}/correct）。 */
    public record NormalizedCorrectRequest(Map<String, Object> fields, List<String> issues) {
    }

    /** 疑似重复案件视图（GET /duplicate-review）。 */
    public record DuplicateCaseView(long id, String type, String status, int score,
                                    String confidence, List<Object> evidence,
                                    Map<String, Object> a, Map<String, Object> b,
                                    Long aCompanyId, Long bRawId, Long bCompanyId,
                                    OffsetDateTime createdAt,
                                    List<DuplicateDecisionView> decisions) {
    }

    /** 处置决策视图（来源回溯：谁在何时以什么动作处置的）。 */
    public record DuplicateDecisionView(String action, OffsetDateTime at, String note,
                                        Map<String, Object> fields, Map<String, Object> result) {
    }

    /** 人工处置请求（POST /duplicate-review/{caseId}/resolve）。 */
    public record DuplicateResolveRequest(String action, String note,
                                          Map<String, Object> mergeFields) {
    }

    /** 批次处理请求（POST /imports/{batchId}/process）。 */
    public record ImportBatchProcessRequest(List<Long> rawIds) {
    }

    /** 批次行级账本视图（GET /imports/{batchId}/rows）。 */
    public record ImportBatchRowView(int rowNo,
                                     @JsonSerialize(using = ToStringSerializer.class) Long rawId,
                                     String label, String outcome,
                                     String message,
                                     @JsonSerialize(using = ToStringSerializer.class) Long companyId,
                                     @JsonSerialize(using = ToStringSerializer.class) Long caseId,
                                     Map<String, Object> values, OffsetDateTime createdAt) {
    }
}
