package com.pcb.leadintelligence.leadgen.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.leadgen.domain.CrawlTask;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskLog;
import com.pcb.leadintelligence.leadgen.domain.CrawlTaskStatus;
import com.pcb.leadintelligence.leadgen.mapper.CrawlTaskLogMapper;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * HTTP 采集执行器（J11）：Worker/Collector 角色真正执行采集——调仿真上游 REST，
 * 把上游原始记录原样落 {@code raw_data}，并写任务日志。
 *
 * <h2>为什么不直接写 CRM</h2>
 * 采集进程只写 {@code raw_data}（带来源平台、来源 URL、外部记录 ID、许可依据），
 * 导入动作才推进 companies（API-07.04 数据中心）。「原始记录保持可追溯，
 * 规范化永不覆盖它」。
 *
 * <h2>失败语义</h2>
 * 上游超时/5xx/坏 JSON 一律抛异常，由 {@code CrawlTaskService} 走失败退避/死信；
 * 本实现不吞异常返回空结果，否则「失败重试」永远不会发生（CrawlExecutor 契约）。
 *
 * <p>域名重复检测等 CRM 侧校验全部留给导入动作；本执行器只落原始记录
 * （唯一键 {@code (task_id, provider_record_id)} 让重复投递幂等）。
 */
@Component
@Conditional(WorkerOrCollectorRoleCondition.class)
public class HttpCrawlExecutor implements CrawlExecutor {

    private static final Logger log = LoggerFactory.getLogger(HttpCrawlExecutor.class);

    private final RestClient client;
    private final RawRecordMapper rawRecordMapper;
    private final CrawlTaskLogMapper logMapper;
    private final ObjectMapper mapper;

    public HttpCrawlExecutor(@Value("${app.crawl.mock-upstream-url:http://localhost:8090}") String upstreamBaseUrl,
                            RawRecordMapper rawRecordMapper, CrawlTaskLogMapper logMapper) {
        this.client = RestClient.builder().baseUrl(upstreamBaseUrl).build();
        this.rawRecordMapper = rawRecordMapper;
        this.logMapper = logMapper;
        this.mapper = new ObjectMapper();
    }

    @Override
    public CrawlOutcome execute(CrawlTask task) {
        int attempt = task.getAttempt() == null ? 1 : task.getAttempt();
        log(task, attempt, "INFO", "开始采集 attempt=" + attempt + " source=" + task.getSourceType()
                + " keyword=" + task.getKeyword());
        try {
            JsonNode response = client.get()
                    .uri(uri -> uri.path("/search")
                            .queryParam("keyword", task.getKeyword() == null ? "" : task.getKeyword())
                            .queryParam("country", task.getCountryCode() == null ? "" : task.getCountryCode())
                            .queryParam("limit", 20)
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null || !response.has("records")) {
                throw new RestClientException("仿真上游返回体缺少 records 字段");
            }
            int found = 0;
            int stored = 0;
            int duplicates = 0;
            for (JsonNode record : response.get("records")) {
                found++;
                int inserted = rawRecordMapper.insertIgnore(nextId(), task.getOwnerId(), task.getId(),
                        task.getSearchId(), providerOf(task, record), sourceTypeOf(task, record),
                        text(record, "sourceUrl", null),
                        text(record, "providerRecordId", "noid-" + UUID.randomUUID()),
                        task.getKeyword(), task.getCountryCode(), OffsetDateTime.now(ZoneOffset.UTC),
                        text(record, "licenseBasis", "SIMULATED_PROVIDER"),
                        "crawl-" + task.getId() + "-" + text(record, "providerRecordId", "noid"),
                        "RAW", record.toString(), OffsetDateTime.now(ZoneOffset.UTC));
                if (inserted == 1) {
                    stored++;
                } else {
                    // 同 (task_id, provider_record_id) 重复投递：只保留一份，计入重复。
                    duplicates++;
                }
            }
            log(task, attempt, "INFO",
                    "采集完成 found=" + found + " stored=" + stored + " duplicates=" + duplicates);
            // 零结果且来源成功为完成（API-CONTRACT.md §4）：返回 COMPLETED，计数如实上报。
            return new CrawlOutcome(CrawlTaskStatus.COMPLETED, found, stored, duplicates, 0, null);
        } catch (RestClientException e) {
            log(task, attempt, "ERROR", "上游调用失败：" + e.getMessage());
            throw e;
        }
    }

    private void log(CrawlTask task, int attempt, String level, String message) {
        CrawlTaskLog entry = new CrawlTaskLog();
        entry.setId(nextId());
        entry.setTaskId(task.getId());
        entry.setAttempt(attempt);
        entry.setLoggedAt(OffsetDateTime.now(ZoneOffset.UTC));
        entry.setLevel(level);
        entry.setMessage(message);
        logMapper.insert(entry);
    }

    private static String providerOf(CrawlTask task, JsonNode record) {
        return text(record, "provider", task.getSourceType());
    }

    private static String sourceTypeOf(CrawlTask task, JsonNode record) {
        return text(record, "sourceType", task.getSourceType());
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            return fallback;
        }
        return value.asText();
    }

    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
