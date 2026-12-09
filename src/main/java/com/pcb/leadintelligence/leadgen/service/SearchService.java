package com.pcb.leadintelligence.leadgen.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.LeadSource;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import com.pcb.leadintelligence.leadgen.domain.Search;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchFilters;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchResultRecordView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.SearchWithTasks;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.CrawlTaskView;
import com.pcb.leadintelligence.leadgen.execution.CrawlExecutor;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskMapper;
import com.pcb.leadintelligence.leadgen.mapper.LeadSourceMapper;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import com.pcb.leadintelligence.leadgen.mapper.SearchMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 搜索父任务服务（API-07.02，API-CONTRACT §4）。
 *
 * <p>一个搜索记录下每个已启用来源一条采集子任务；同步返回 202 + Location，不等待采集完成。
 * 零结果是正常结果（不是错误）。幂等键在 Owner 范围内唯一（{@code uk_searches_owner_idem}）：
 * 同键重放直接命中已有搜索，不产生第二条搜索，也不重跑采集。
 *
 * <p>搜索状态按子任务聚合推导（读取时重算，不信单列快照）：
 * 全部 COMPLETED→COMPLETED；部分完成→PARTIAL_SUCCESS；全部 FAILED→FAILED；
 * 全部 CANCELLED→CANCELLED；否则 RUNNING。
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    /** 已知国家代码 → 名称（结果页 countryName；未收录的代码保持 null，不猜测）。 */
    private static final Map<String, String> COUNTRY_NAMES = Map.ofEntries(
            Map.entry("CN", "中国"), Map.entry("HK", "中国香港"), Map.entry("TW", "中国台湾"),
            Map.entry("US", "美国"), Map.entry("JP", "日本"), Map.entry("KR", "韩国"),
            Map.entry("DE", "德国"), Map.entry("UK", "英国"), Map.entry("SG", "新加坡"),
            Map.entry("VN", "越南"), Map.entry("TH", "泰国"), Map.entry("MY", "马来西亚"),
            Map.entry("IN", "印度"), Map.entry("ID", "印度尼西亚"), Map.entry("PH", "菲律宾"),
            Map.entry("RU", "俄罗斯"), Map.entry("IT", "意大利"), Map.entry("FR", "法国"),
            Map.entry("NL", "荷兰"), Map.entry("ES", "西班牙"), Map.entry("MX", "墨西哥"),
            Map.entry("BR", "巴西"), Map.entry("AE", "阿联酋"), Map.entry("SA", "沙特阿拉伯"));

    private final SearchMapper searchMapper;
    private final LeadSourceMapper sourceMapper;
    private final CrawlTaskMapper taskMapper;
    private final RawRecordMapper rawRecordMapper;
    private final CrawlTaskService crawlTaskService;
    private final CrawlTaskQueryService crawlTaskQueryService;
    private final ObjectMapper objectMapper;

    public SearchService(SearchMapper searchMapper,
                         LeadSourceMapper sourceMapper,
                         CrawlTaskMapper taskMapper,
                         RawRecordMapper rawRecordMapper,
                         CrawlTaskService crawlTaskService,
                         CrawlTaskQueryService crawlTaskQueryService,
                         ObjectMapper objectMapper) {
        this.searchMapper = searchMapper;
        this.sourceMapper = sourceMapper;
        this.taskMapper = taskMapper;
        this.rawRecordMapper = rawRecordMapper;
        this.crawlTaskService = crawlTaskService;
        this.crawlTaskQueryService = crawlTaskQueryService;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------
    // 创建（202 + Location）
    // ------------------------------------------------------------------

    /**
     * 创建搜索：为每个已启用来源（或请求指定的来源）建一条采集子任务。
     *
     * <p>返回值带 {@code replayed}：幂等键命中已有搜索时为 true（前端据此提示「重放」）。
     */
    @Transactional
    public SearchWithTasks create(long ownerId, SearchRequest request) {
        String idempotencyKey = request.idempotencyKey();
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Search existing = searchMapper.findByIdempotency(ownerId, idempotencyKey);
            if (existing != null) {
                log.info("搜索幂等重放 owner={} searchId={} key={}", ownerId, existing.getId(), idempotencyKey);
                List<CrawlTask> existingTasks = tasksOf(ownerId, existing.getId());
                return new SearchWithTasks(toView(existing, existingTasks),
                        crawlTaskQueryService.viewsOf(existingTasks), true);
            }
        }

        Search search = new Search();
        search.setId(nextId());
        search.setOwnerId(ownerId);
        search.setKeyword(request.keyword());
        search.setCountryCode(request.country());
        search.setRegion(request.region());
        search.setIndustry(request.industry());
        search.setProduct(request.product());
        search.setCompanyType(request.companyType());
        search.setResultLimit(request.limit() == null ? 25 : request.limit());
        search.setFilters(toFiltersJson(request.filters()));
        search.setSources(toSourcesJson(request.sources()));
        search.setStatus("RUNNING");
        search.setResultCount(0);
        search.setIdempotencyKey(idempotencyKey);
        searchMapper.insert(search);

        List<CrawlTask> tasks = createChildTasks(ownerId, search, request);
        log.info("搜索已创建 owner={} searchId={} tasks={}", ownerId, search.getId(), tasks.size());
        return new SearchWithTasks(toView(search, tasks), crawlTaskQueryService.viewsOf(tasks), false);
    }

    /** 本次搜索选择的来源：请求指定则按指定（含未配置/停用的也可显式选），否则全部已启用来源。 */
    private List<LeadSource> selectedSources(long ownerId, SearchRequest request) {
        List<String> requested = request.sources();
        if (requested != null && !requested.isEmpty()) {
            List<LeadSource> picked = new ArrayList<>();
            for (String code : requested) {
                sourceMapper.findAllByOwner(ownerId).stream()
                        .filter(row -> code.equalsIgnoreCase(row.getType()))
                        .findFirst()
                        .ifPresent(picked::add);
            }
            return picked;
        }
        return sourceMapper.findAllByOwner(ownerId).stream()
                .filter(row -> Boolean.TRUE.equals(row.getEnabled()))
                .toList();
    }

    private List<CrawlTask> createChildTasks(long ownerId, Search search, SearchRequest request) {
        List<CrawlTask> tasks = new ArrayList<>();
        for (LeadSource source : selectedSources(ownerId, request)) {
            CrawlTaskService.CreateCrawlTaskRequest child =
                    new CrawlTaskService.CreateCrawlTaskRequest(
                            search.getKeyword() + " @ " + source.getName(),
                            source.getType(),
                            search.getKeyword(),
                            search.getCountryCode(),
                            sourceConfigJson(source),
                            3);
            CrawlTask created = crawlTaskService.create(ownerId, child, "search:" + search.getId());
            // 子任务 → 搜索父任务的外键（create 不知道搜索，这里回写锚点）。
            taskMapper.linkSearch(created.getId(), search.getId());
            tasks.add(created);
        }
        return tasks;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<SearchView> list(long ownerId, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        List<Search> rows = searchMapper.findPageByOwner(ownerId, size, offset);
        return rows.stream()
                .map(row -> toView(row, tasksOf(ownerId, row.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public SearchWithTasks get(long ownerId, long id) {
        Search search = searchMapper.findByOwnerAndId(ownerId, id);
        if (search == null) {
            return null;
        }
        List<CrawlTask> tasks = tasksOf(ownerId, id);
        return new SearchWithTasks(toView(search, tasks), crawlTaskQueryService.viewsOf(tasks), false);
    }

    /** 搜索结果页：跨来源按公司聚合（email 为 null 表示源不提供，绝不猜测）。 */
    @Transactional(readOnly = true)
    public List<SearchResultRecordView> results(long ownerId, long searchId) {
        Search search = searchMapper.findByOwnerAndId(ownerId, searchId);
        if (search == null) {
            return List.of();
        }
        Map<Long, List<RawRecord>> byTask = new HashMap<>();
        for (CrawlTask task : tasksOf(ownerId, searchId)) {
            byTask.put(task.getId(), rawRecordMapper.findByTaskId(task.getId()));
        }
        // 按公司名聚合：同一家公司多个来源出现只保留一条（source 取首个）。
        Map<String, SearchResultRecordView> aggregated = new LinkedHashMap<>();
        for (CrawlTask task : tasksOf(ownerId, searchId)) {
            for (RawRecord raw : rawRecordMapper.findByTaskId(task.getId())) {
                String companyName = payloadString(raw.getPayload(), "companyName");
                if (companyName == null || companyName.isBlank()) {
                    continue;
                }
                SearchResultRecordView view = toResultView(raw, task, search);
                aggregated.putIfAbsent(companyName, view);
            }
        }
        return List.copyOf(aggregated.values());
    }

    // ------------------------------------------------------------------
    // 状态推导（API-CONTRACT §4 终态聚合）
    // ------------------------------------------------------------------

    /** 搜索状态按子任务聚合：全部 COMPLETED→COMPLETED；部分完成→PARTIAL_SUCCESS；
     *  全部 FAILED→FAILED；全部 CANCELLED→CANCELLED；否则 RUNNING。 */
    static String deriveSearchStatus(List<CrawlTask> tasks) {
        if (tasks.isEmpty()) {
            return "COMPLETED";
        }
        boolean anyCompleted = false;
        boolean anyFailed = false;
        boolean anyCancelled = false;
        boolean allTerminal = true;
        for (CrawlTask task : tasks) {
            String status = task.getStatus();
            if (!"COMPLETED".equals(status) && !"FAILED".equals(status)
                    && !"CANCELLED".equals(status) && !"PARTIAL_SUCCESS".equals(status)) {
                allTerminal = false;
            }
            if ("COMPLETED".equals(status) || "PARTIAL_SUCCESS".equals(status)) {
                anyCompleted = true;
            }
            if ("FAILED".equals(status) || "DEAD_LETTER".equals(status)) {
                anyFailed = true;
            }
            if ("CANCELLED".equals(status)) {
                anyCancelled = true;
            }
        }
        if (allTerminal) {
            if (anyCancelled && tasks.stream().allMatch(t -> "CANCELLED".equals(t.getStatus()))) {
                return "CANCELLED";
            }
            if (anyCompleted && anyFailed) {
                return "PARTIAL_SUCCESS";
            }
            if (anyCompleted) {
                return "COMPLETED";
            }
            return "FAILED";
        }
        return "RUNNING";
    }

    private int resultCountOf(Search search, List<CrawlTask> tasks) {
        int count = 0;
        for (CrawlTask task : tasks) {
            count += (int) rawRecordMapper.countByTaskAndStatus(search.getOwnerId(), task.getId(), "RAW");
        }
        return count;
    }

    // ------------------------------------------------------------------
    // 视图组装
    // ------------------------------------------------------------------

    private SearchView toView(Search search, List<CrawlTask> tasks) {
        String status = deriveSearchStatus(tasks);
        List<Long> taskIds = tasks.stream().map(CrawlTask::getId).toList();
        return new SearchView(
                search.getId(),
                search.getKeyword(),
                search.getCountryCode(),
                COUNTRY_NAMES.get(search.getCountryCode()),
                search.getRegion(),
                search.getIndustry(),
                search.getProduct(),
                search.getCompanyType(),
                search.getResultLimit(),
                fromSourcesJson(search.getSources()),
                fromFiltersJson(search.getFilters()),
                search.getCreatedAt(),
                status,
                resultCountOf(search, tasks),
                taskIds,
                search.getIdempotencyKey());
    }

    private List<CrawlTask> tasksOf(long ownerId, long searchId) {
        return taskMapper.findBySearch(ownerId, searchId);
    }

    private SearchResultRecordView toResultView(RawRecord raw, CrawlTask task, Search search) {
        String payload = raw.getPayload();
        String companyName = payloadString(payload, "companyName");
        String website = payloadString(payload, "website");
        String domain = domainOf(website);
        String email = payloadString(payload, "email");
        String industry = payloadString(payload, "industry");
        String companyType = payloadString(payload, "companyType");
        String region = payloadString(payload, "region");
        boolean complete = email != null && website != null;
        boolean partial = (email != null) != (website != null);
        String completeness = complete ? "COMPLETE" : (partial ? "PARTIAL" : "NO_EMAIL");
        return new SearchResultRecordView(
                raw.getId(),
                raw.getId(),
                raw.getTaskId(),
                raw.getSearchId(),
                task.getSourceType(),
                companyName,
                raw.getCountryCode(),
                COUNTRY_NAMES.get(raw.getCountryCode()),
                region != null ? region : search.getRegion(),
                website,
                domain,
                email,
                industry,
                companyType,
                raw.getCollectedAt(),
                completeness,
                mapProcessingStatus(raw.getProcessingStatus()),
                raw.getCompanyId());
    }

    private static String mapProcessingStatus(String status) {
        return switch (status == null ? "RAW" : status) {
            case "RAW", "NORMALIZED" -> "NEW";
            case "IN_REVIEW", "REVIEW" -> "IN_REVIEW";
            case "IMPORTED" -> "IMPORTED";
            case "LINKED" -> "LINKED";
            case "FAILED" -> "REJECTED";
            default -> "NEW";
        };
    }

    private static String domainOf(String website) {
        if (website == null || website.isBlank()) {
            return null;
        }
        String host = website.replaceFirst("^https?://", "").replaceFirst("/.*$", "");
        int colon = host.indexOf(':');
        return colon > 0 ? host.substring(0, colon) : host;
    }

    private String payloadString(String payload, String field) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> values = objectMapper.readValue(payload, new TypeReference<>() {
            });
            Object value = values.get(field);
            return value == null ? null : String.valueOf(value);
        } catch (Exception e) {
            return null;
        }
    }

    private String sourceConfigJson(LeadSource source) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("sourceId", source.getId());
        config.put("sourceName", source.getName());
        config.put("provider", source.getProvider());
        config.put("license", source.getLicense());
        config.put("rateLimit", source.getRateLimit());
        try {
            return objectMapper.writeValueAsString(config);
        } catch (Exception e) {
            throw new IllegalStateException("来源配置序列化失败", e);
        }
    }

    private String toSourcesJson(List<String> sources) {
        if (sources == null || sources.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(sources);
        } catch (Exception e) {
            throw new IllegalStateException("sources 序列化失败", e);
        }
    }

    private String toFiltersJson(SearchFilters filters) {
        if (filters == null) {
            return null;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("websiteRequired", filters.websiteRequired());
        values.put("emailRequired", filters.emailRequired());
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception e) {
            throw new IllegalStateException("filters 序列化失败", e);
        }
    }

    private SearchFilters fromFiltersJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> values = objectMapper.readValue(json, new TypeReference<>() {
            });
            return new SearchFilters(
                    Boolean.TRUE.equals(values.get("websiteRequired")),
                    Boolean.TRUE.equals(values.get("emailRequired")));
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> fromSourcesJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
