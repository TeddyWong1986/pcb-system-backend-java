package com.pcb.leadintelligence.leadgen.mock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仿真上游（J11 M2）：给采集 Worker 提供一个可重复的 REST 供应商夹具。
 *
 * <p>本轮无真实供应商授权，真实来源按许可及账号实际状态另行记录；仿真数据确定性生成
 * （同一 keyword/country 永远同一批记录），重复投递因此可验证幂等五态与「零结果为完成」。
 *
 * <p>仅 {@code app.role=mock-upstream} 角色装配；与 API/Worker 同一 jar，Compose 按角色启动。
 */
@RestController
@ConditionalOnProperty(name = "app.role", havingValue = "mock-upstream")
@Tag(name = "仿真上游", description = "J11 M2 采集夹具：确定性合成供应商记录")
public class MockUpstreamController {

    private static final Logger log = LoggerFactory.getLogger(MockUpstreamController.class);

    private static final String[] INDUSTRIES = {"PCB Manufacturing", "Electronics Assembly",
            "Semiconductor Packaging", "Consumer Electronics"};
    private static final String[] REGIONS = {"Guangdong", "Zhejiang", "Jiangsu", "Shanghai"};
    private static final String[] COMPANY_TYPES = {"Manufacturer", "Trader", "Distributor"};

    @GetMapping("/search")
    @Operation(summary = "仿真搜索（确定性合成记录：本轮无真实供应商授权）")
    public Map<String, Object> search(@RequestParam(defaultValue = "") String keyword,
                                     @RequestParam(defaultValue = "") String country,
                                     @RequestParam(defaultValue = "5") int limit) {
        int count = Math.max(0, Math.min(limit, 20));
        List<Map<String, Object>> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(record(keyword, country, i));
        }
        log.info("仿真上游返回记录数 keyword={} country={} count={}", keyword, country, count);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("provider", "mock");
        response.put("records", records);
        return response;
    }

    @GetMapping("/health")
    @Operation(summary = "夹具健康（Compose healthcheck）")
    public Map<String, Object> health() {
        return Map.of("status", "UP");
    }

    /** 确定性合成一条记录：同一 (keyword, country, seq) 永远同一内容，可重复验证幂等。 */
    private static Map<String, Object> record(String keyword, String country, int seq) {
        String safeKeyword = keyword.isBlank() ? "pcb" : keyword;
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("provider", "mock");
        record.put("sourceType", "WEBSITE");
        record.put("providerRecordId", "mock-" + safeKeyword + "-" + country + "-" + seq);
        record.put("companyName", safeKeyword + " Electronics " + (seq + 1));
        record.put("website", "https://www.example" + (seq + 1) + ".com");
        record.put("email", "sales" + (seq + 1) + "@example" + (seq + 1) + ".com");
        record.put("industry", INDUSTRIES[seq % INDUSTRIES.length]);
        record.put("companyType", COMPANY_TYPES[seq % COMPANY_TYPES.length]);
        record.put("region", REGIONS[seq % REGIONS.length]);
        record.put("countryCode", country.isBlank() ? "CN" : country);
        record.put("sourceUrl", "https://www.example" + (seq + 1) + ".com/about");
        record.put("licenseBasis", "SIMULATED_PROVIDER");
        return record;
    }
}
