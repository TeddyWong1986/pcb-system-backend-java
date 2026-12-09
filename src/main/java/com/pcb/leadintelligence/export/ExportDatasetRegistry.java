package com.pcb.leadintelligence.export;

import com.pcb.leadintelligence.export.mapper.ExportMapper;
import com.pcb.leadintelligence.export.web.dto.ExportDatasetDescriptor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据集注册表：导出列白名单（服务端唯一来源）。
 *
 * <p>为什么白名单在服务端而不是信任客户端列名：导出是「授权范围的数据离开系统」的通道，
 * 客户端改列名、加列、注入列都必须被拒/忽略——白名单让「导出什么」由后端决定，
 * 前端 {@code columns} 参数只用于选择子集，永远不能扩大范围。
 *
 * <p>当前已实现数据集：{@code companies}、{@code contacts}（leads/followups/emails 等
 * 数据集随对应业务任务（J11+）注册；未注册的数据集 → 400 VALIDATION_FAILED）。
 */
@Component
public class ExportDatasetRegistry {

    /** companies 导出列（白名单，V1+V3 列子集，绝不包含凭据类列；camelCase 与 API 契约一致）。 */
    private static final List<String> COMPANIES_COLUMNS = List.of(
            "id", "companyName", "domain", "countryCode", "leadStatus", "leadGrade",
            "source", "sourceLabel", "email", "region", "revenuePeriod", "revenueSource",
            "completeness", "archivedAt", "createdAt");

    /** contacts 导出列（白名单）。 */
    private static final List<String> CONTACTS_COLUMNS = List.of(
            "id", "companyId", "fullName", "jobTitle", "email", "emailStatus",
            "phone", "country", "archivedAt", "createdAt");

    private final ExportMapper exportMapper;

    public ExportDatasetRegistry(ExportMapper exportMapper) {
        this.exportMapper = exportMapper;
    }

    /** 已注册数据集目录（GET /api/v1/export/datasets）。 */
    public List<ExportDatasetDescriptor> describe(Long ownerId) {
        List<ExportDatasetDescriptor> result = new ArrayList<>();
        result.add(new ExportDatasetDescriptor("companies", "公司（未归档）",
                exportMapper.countCompanies(ownerId), displayColumns(COMPANIES_COLUMNS),
                filterableColumns("companies")));
        result.add(new ExportDatasetDescriptor("contacts", "联系人（未归档）",
                exportMapper.countContacts(ownerId), displayColumns(CONTACTS_COLUMNS),
                filterableColumns("contacts")));
        return result;
    }

    /** 目录页展示列数（完整白名单以导出结果为准）。 */
    private static final int UI_DISPLAY_COLUMNS = 8;

    private List<String> displayColumns(List<String> whitelist) {
        return whitelist.size() <= UI_DISPLAY_COLUMNS ? whitelist : whitelist.subList(0, UI_DISPLAY_COLUMNS);
    }

    /** 列白名单；未注册数据集 → null（调用方转 400）。 */
    public List<String> columns(String dataset) {
        return switch (dataset) {
            case "companies" -> COMPANIES_COLUMNS;
            case "contacts" -> CONTACTS_COLUMNS;
            default -> null;
        };
    }

    /** 数据集中文标签（下载文件名用）。 */
    public String label(String dataset) {
        return switch (dataset) {
            case "companies" -> "公司";
            case "contacts" -> "联系人";
            default -> dataset;
        };
    }

    /** 可筛选参数白名单（保持筛选语义；其余 query 参数被忽略）。 */
    public List<String> filterableColumns(String dataset) {
        Map<String, List<String>> perDataset = new LinkedHashMap<>();
        perDataset.put("companies", List.of("leadStatus", "source", "leadGrade", "countryCode", "keyword"));
        perDataset.put("contacts", List.of("emailStatus", "companyId"));
        return perDataset.getOrDefault(dataset, List.of());
    }
}
