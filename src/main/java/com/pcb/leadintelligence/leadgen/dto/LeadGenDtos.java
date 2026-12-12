package com.pcb.leadintelligence.leadgen.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * Lead Generation 模块对外 DTO（J11，API-07.01～07.04）。
 *
 * <p>口径：
 * <ul>
 *   <li>搜索（API-07.02）同步返回 202 + Location，不等待采集完成；零结果是正常结果；</li>
 *   <li>采集任务（API-07.03）读取时推导实时状态与进度（status/target/progress），
 *       不以单列快照为准；</li>
 *   <li>数据中心（API-07.04）原始记录保留来源平台/来源 URL/外部记录 ID/关键词/
 *       采集时间/许可依据，email 为 null 表示源不提供，绝不猜测；</li>
 *   <li>凭据永不出现在任何响应里：数据源只回 credentialHint（末 4 位）。</li>
 * </ul>
 */
public final class LeadGenDtos {

    private LeadGenDtos() {
    }

    // ------------------------------------------------------------------
    // API-07.01 数据源
    // ------------------------------------------------------------------

    /** 新增/更新数据源配置（{@code credential} 只写不回显，空值不覆盖已存凭据）。 */
    public record SourceConfigRequest(String name,
                                      String type,
                                      String provider,
                                      String license,
                                      Object scope,
                                      String credential,
                                      Integer rateLimit,
                                      String note) {
    }

    /** 启用/停用数据源。 */
    public record SourceEnabledRequest(boolean enabled) {
    }

    /** 数据源视图：能力标签由配置与试连/运行证据推导，不落库。 */
    public record SourceView(Long id,
                            String name,
                            String type,
                            String capability,
                            String provider,
                            String license,
                            String credentialHint,
                            Integer rateLimit,
                            Object scope,
                            String note,
                            boolean enabled,
                            OffsetDateTime lastTestAt,
                            String lastTestResult,
                            String lastTestMessage,
                            String reason,
                            OffsetDateTime lastRunAt,
                            String lastRunStatus,
                            long taskCount) {
    }

    /** 试连结果（只写状态与计数，不回显凭据）。 */
    public record SourceTestResponse(boolean ok,
                                     String message,
                                     OffsetDateTime testedAt) {
    }

    // ------------------------------------------------------------------
    // API-07.02 搜索
    // ------------------------------------------------------------------

    /** 搜索条件：{@code sources} 为空表示全部已启用来源；{@code filters} 控制
     *  官网/邮箱过滤（email 缺失是来源事实，不猜测）。 */
    public record SearchRequest(String keyword,
                                String country,
                                String region,
                                String industry,
                                String product,
                                String companyType,
                                Integer limit,
                                List<String> sources,
                                SearchFilters filters,
                                String idempotencyKey) {
    }

    /** 官网/邮箱过滤开关。 */
    public record SearchFilters(boolean websiteRequired,
                                boolean emailRequired) {
    }

    /** 搜索父任务视图。 */
    public record SearchView(Long id,
                             String keyword,
                             String countryCode,
                             String countryName,
                             String region,
                             String industry,
                             String product,
                             String companyType,
                             Integer limit,
                             List<String> sources,
                             SearchFilters filters,
                             OffsetDateTime createdAt,
                             String status,
                             int resultCount,
                             List<Long> taskIds,
                             String idempotencyKey) {
    }

    /** 搜索详情：一个搜索记录 + 它的采集子任务（历史页）。 */
    public record SearchWithTasks(SearchView search,
                                  List<CrawlTaskView> tasks,
                                  boolean replayed) {
    }

    /** 搜索结果记录（跨来源按公司聚合，email 为 null 表示源不提供）。 */
    public record SearchResultRecordView(Long id,
                                         Long rawId,
                                         Long taskId,
                                         Long searchId,
                                         String source,
                                         String companyName,
                                         String countryCode,
                                         String countryName,
                                         String region,
                                         String website,
                                         String domain,
                                         String email,
                                         String industry,
                                         String companyType,
                                         OffsetDateTime collectedAt,
                                         String completeness,
                                         String status,
                                         Long companyId) {
    }

    // ------------------------------------------------------------------
    // API-07.03 采集任务
    // ------------------------------------------------------------------

    /** 采集任务视图（读取时推导实时状态与进度）。 */
    public record CrawlTaskView(Long id,
                                Long searchId,
                                String source,
                                String sourceName,
                                String keyword,
                                String countryCode,
                                String countryName,
                                Integer limit,
                                String status,
                                int attempt,
                                int found,
                                int stored,
                                int duplicates,
                                int failed,
                                int filtered,
                                boolean knowsTotal,
                                int target,
                                int progress,
                                OffsetDateTime createdAt,
                                OffsetDateTime startedAt,
                                OffsetDateTime finishedAt,
                                String error,
                                boolean cancelRequested) {
    }

    /** 采集任务统计卡（与列表页一次请求返回，stats 由一条分组查询得出）。 */
    public record CrawlTaskStats(long total,
                                 long pending,
                                 long running,
                                 long completed,
                                 long partial,
                                 long failed,
                                 long cancelled) {
    }

    /** 日志行（脱敏：只写状态与计数，不写凭据/请求头）。 */
    public record CrawlTaskLogView(OffsetDateTime at,
                                   String level,
                                   int attempt,
                                   String msg) {
    }

    /** 日志抽屉：按尝试分组的日志（attempts 供前端分组渲染）。 */
    public record CrawlLogsResponse(List<Integer> attempts,
                                    List<CrawlTaskLogView> lines) {
    }

    // ------------------------------------------------------------------
    // API-07.04 原始数据 / 导入
    // ------------------------------------------------------------------

    /** 原始记录视图：上游返回原样保留，来源与许可依据可追溯。 */
    public record RawRecordView(Long id,
                                Long resultId,
                                Long taskId,
                                Long searchId,
                                String provider,
                                String sourceType,
                                String sourceUrl,
                                String providerRecordId,
                                String keyword,
                                OffsetDateTime collectedAt,
                                String licenseBasis,
                                String idempotencyKey,
                                String processingStatus,
                                Object payload) {
    }

    /**
     * 单条导入结果（幂等五态）：
     * CREATED / LINKED_EXISTING / SENT_TO_REVIEW / ALREADY_IMPORTED / ALREADY_IN_REVIEW。
     */
    public record RawImportResult(String outcome,
                                  @JsonSerialize(using = ToStringSerializer.class) Long companyId,
                                  @JsonSerialize(using = ToStringSerializer.class) Long similarCompanyId) {
    }

    /** 导入批次请求（{@code total} 是受理时的计划数）。 */
    public record ImportBatchRequest(String type,
                                     String label,
                                     Integer total) {
    }

    /** 导入批次视图。
     *
     * <p>API-08.04：补齐逐行结果汇总（created/linked/review/skipped/failed）与文件/来源口径，
     * 使导入历史页与批次详情页能直接查回真实结果；原有 6 个字段语义不变（追加在尾部，
     * 对既有调用方兼容）。
     */
    public record ImportBatchView(@JsonSerialize(using = ToStringSerializer.class) Long id,
                                  String type,
                                  String label,
                                  int total,
                                  int imported,
                                  OffsetDateTime createdAt,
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
                                  OffsetDateTime finishedAt) {
    }
}
