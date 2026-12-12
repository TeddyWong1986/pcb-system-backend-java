package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 公司 CSV 导入 DTO（API-08.04 数据中心导入入口）。
 *
 * <p>与联系人 CSV 导入（API-06.03）同构：预检只读、逐行结果、行号从 2 起（表头占第 1 行）；
 * 不同的是公司导入有三种落点——新建（create）、域名命中已有公司（link）、
 * 归一化名称命中疑似重复（review），与 J12 统一导入管道同一套判定顺序。
 */
public final class CompanyImportDtos {

    private CompanyImportDtos() {
    }

    /** 预检/导入请求体：rows 是已解析的 CSV 行（服务端不读本地文件路径）。 */
    public record CompanyImportPayload(String fileName,
                                       List<String> headers,
                                       List<Map<String, String>> rows,
                                       String delimiter,
                                       String source,
                                       String license,
                                       String idempotencyKey) {
    }

    /** 逐行问题（invalid 与 warnings 共用）。 */
    public record ImportIssue(int row,
                              String message) {
    }

    /** 预检计数：三种落点 + 非法行。 */
    public record ImportPreviewCounts(int create,
                                      int link,
                                      int review,
                                      int invalid) {
    }

    /** 预检样例（最多 5 行，供确认弹窗展示）。 */
    public record ImportPreviewSample(int row,
                                      String companyName,
                                      String countryCode,
                                      String domain,
                                      String outcome,
                                      String match) {
    }

    /** 预检结果：不写任何数据。 */
    public record CompanyImportPreview(int rows,
                                       ImportPreviewCounts counts,
                                       List<ImportIssue> invalid,
                                       List<ImportIssue> warnings,
                                       List<ImportPreviewSample> sample,
                                       String ruleVersion,
                                       String fileName,
                                       String delimiter,
                                       List<String> unknownColumns) {
    }

    /** 导入结果：批次账本视图（与 {@code GET /imports/{batchId}} 同口径）+ 重放标记。 */
    public record CompanyImportBatch(@JsonSerialize(using = ToStringSerializer.class) Long id,
                                     String type,
                                     String label,
                                     int total,
                                     int imported,
                                     int created,
                                     int linked,
                                     int review,
                                     int skipped,
                                     int failed,
                                     String status,
                                     String ruleVersion,
                                     String fileName,
                                     String entity,
                                     String source,
                                     String license,
                                     String delimiter,
                                     OffsetDateTime createdAt,
                                     OffsetDateTime finishedAt,
                                     boolean replayed) {
    }
}
