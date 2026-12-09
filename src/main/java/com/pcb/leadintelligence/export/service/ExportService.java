package com.pcb.leadintelligence.export.service;

import com.pcb.leadintelligence.export.ExportCsvWriter;
import com.pcb.leadintelligence.export.ExportDatasetRegistry;
import com.pcb.leadintelligence.export.mapper.ExportMapper;
import com.pcb.leadintelligence.export.web.dto.ExportResult;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 授权导出服务：列白名单 + 分批(keyset)流式读取 + CSV 写出。
 *
 * <p>内存与总行数无关：每批 {@code app.settings.export-batch-size} 行（默认 500），
 * 写完即弃；SQL 只 SELECT 白名单列，归属条件 {@code owner_id} 永远由服务端注入。
 *
 * <p>凭据绝不出现在导出里：companies/contacts 的列白名单本身就不含 credential_vault 任何列，
 * 且导出 SQL 不 JOIN 该表——「导出不含明文凭据」由白名单 + 不 JOIN 双重保证。
 */
@Service
public class ExportService {

    private static final Logger log = LoggerFactory.getLogger(ExportService.class);

    private final ExportMapper exportMapper;
    private final ExportDatasetRegistry registry;
    private final ExportCsvWriter csvWriter;
    private final int batchSize;

    public ExportService(ExportMapper exportMapper,
                         ExportDatasetRegistry registry,
                         ExportCsvWriter csvWriter,
                         com.pcb.leadintelligence.settings.config.SettingsProperties properties) {
        this.exportMapper = exportMapper;
        this.registry = registry;
        this.csvWriter = csvWriter;
        this.batchSize = Math.max(1, properties.getExportBatchSize());
    }

    /**
     * JSON 导出（GET /api/v1/exports/datasets/{dataset}，当前 Vue 适配器路径）。
     * 分批 keyset 读取后聚合；{@code total} 与筛选后的实际行数一致。
     */
    public ExportResult exportJson(Long ownerId, String dataset, Map<String, String> queryParams) {
        List<String> columns = registry.columns(dataset);
        if (columns == null) {
            throw new BusinessException(ErrorKey.MALFORMED_REQUEST, "未知数据集：" + dataset);
        }
        Map<String, String> filters = whitelistedFilters(dataset, queryParams);
        List<Map<String, Object>> records = new ArrayList<>();
        long total = countRows(ownerId, dataset, filters);
        long afterId = 0;
        while (true) {
            List<Map<String, Object>> batch = readBatch(ownerId, dataset, filters, afterId);
            if (batch.isEmpty()) {
                break;
            }
            records.addAll(project(batch, columns));
            afterId = lastIdOf(batch);
            if (batch.size() < batchSize) {
                break;
            }
        }
        log.info("JSON 导出完成 ownerId={} dataset={} rows={}/{} batchSize={}（列白名单，无凭据）",
                ownerId, dataset, records.size(), total, batchSize);
        return new ExportResult(dataset, columns, records, total, "列白名单导出，绝不含凭据或密钥");
    }

    /** 流式 CSV 导出（GET /.../csv，StreamingResponseBody）。 */
    public void exportCsv(Long ownerId, String dataset, Map<String, String> queryParams,
                          OutputStream out) throws IOException {
        List<String> columns = registry.columns(dataset);
        if (columns == null) {
            throw new BusinessException(ErrorKey.MALFORMED_REQUEST,
                    "未知数据集：" + dataset + "（已注册：" + registry.describe(ownerId)
                            + " 的 dataset 键）");
        }
        Map<String, String> filters = whitelistedFilters(dataset, queryParams);
        csvWriter.writeHeader(out, columns);

        long afterId = 0;
        long written = 0;
        while (true) {
            List<Map<String, Object>> batch = readBatch(ownerId, dataset, filters, afterId);
            if (batch.isEmpty()) {
                break;
            }
            csvWriter.writeRows(out, columns, batch);
            written += batch.size();
            afterId = batch.get(batch.size() - 1).get("id") instanceof Number number
                    ? number.longValue() : afterId;
            if (batch.size() < batchSize) {
                break;
            }
        }
        out.flush();
        log.info("导出完成 ownerId={} dataset={} rows={} batchSize={}（列白名单，无凭据）",
                ownerId, dataset, written, batchSize);
    }

    /** 只取数据集白名单内的筛选参数；其余 query 参数忽略（防止借导出传任意条件）。 */
    private Map<String, String> whitelistedFilters(String dataset, Map<String, String> queryParams) {
        Map<String, String> filters = new LinkedHashMap<>();
        for (String allowed : registry.filterableColumns(dataset)) {
            String value = queryParams.get(allowed);
            if (value != null && !value.isBlank()) {
                filters.put(allowed, value);
            }
        }
        return filters;
    }

    private List<Map<String, Object>> readBatch(Long ownerId, String dataset,
                                                Map<String, String> filters, long afterId) {
        return switch (dataset) {
            case "companies" -> filters.isEmpty()
                    ? exportMapper.exportCompaniesPage(ownerId, afterId, batchSize)
                    : exportMapper.exportCompaniesPageFiltered(ownerId, afterId,
                            filters.get("leadStatus"), filters.get("source"),
                            filters.get("leadGrade"), filters.get("countryCode"),
                            filters.get("keyword"), batchSize);
            case "contacts" -> filters.isEmpty()
                    ? exportMapper.exportContactsPage(ownerId, afterId, batchSize)
                    : exportMapper.exportContactsPageFiltered(ownerId, afterId,
                            filters.get("emailStatus"),
                            parseLong(filters.get("companyId")), batchSize);
            default -> List.of();
        };
    }

    private long countRows(Long ownerId, String dataset, Map<String, String> filters) {
        boolean filtered = !filters.isEmpty();
        return switch (dataset) {
            case "companies" -> filtered
                    ? exportMapper.countCompaniesFiltered(ownerId, filters.get("leadStatus"),
                            filters.get("source"), filters.get("leadGrade"),
                            filters.get("countryCode"), filters.get("keyword"))
                    : exportMapper.countCompanies(ownerId);
            case "contacts" -> filtered
                    ? exportMapper.countContactsFiltered(ownerId, filters.get("emailStatus"),
                            parseLong(filters.get("companyId")))
                    : exportMapper.countContacts(ownerId);
            default -> 0L;
        };
    }

    /** 只保留白名单列（防御性投影：即便 SQL 变更，导出范围也不超白名单）。 */
    private List<Map<String, Object>> project(List<Map<String, Object>> batch, List<String> columns) {
        List<Map<String, Object>> projected = new ArrayList<>(batch.size());
        for (Map<String, Object> row : batch) {
            Map<String, Object> kept = new LinkedHashMap<>();
            for (String column : columns) {
                kept.put(column, row.get(column));
            }
            projected.add(kept);
        }
        return projected;
    }

    private long lastIdOf(List<Map<String, Object>> batch) {
        Object id = batch.get(batch.size() - 1).get("id");
        return id instanceof Number number ? number.longValue() : 0L;
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
