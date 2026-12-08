package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code ContactImportPayload}：CSV 预检与批量导入的请求体。
 *
 * <p>必填（契约 required）：{@code fileName}、{@code rows}、{@code source}、{@code license}。
 * 服务端只处理 {@code rows} 内容，**不读取任何本地文件路径**（契约 import-preview 说明）：
 * 解析、编码、分隔符都由前端完成，后端只做逐行校验与落库。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactImportPayload {

    @jakarta.validation.constraints.NotBlank(message = "fileName is required")
    @jakarta.validation.constraints.Size(max = 255)
    private String fileName;

    /** 表头（可选）：未传时按每行对象的键推断。 */
    private List<String> headers;

    /** 数据行：键为表头，值可为 null（空单元格）。 */
    private List<Map<String, String>> rows = new ArrayList<>();

    @jakarta.validation.constraints.NotBlank(message = "source is required")
    private String source;

    /** 授权/许可依据（数据必须有出处，DATA-SOURCE §10）。 */
    @jakarta.validation.constraints.NotBlank(message = "license is required")
    @jakarta.validation.constraints.Size(min = 1, max = 255)
    private String license;

    /** 分隔符提示（前端解析时用），仅回显，不参与后端解析。 */
    private String delimiter;

    /** 幂等键回落值（契约：Idempotency-Key 请求头缺省时取 body.idempotencyKey）。 */
    private String idempotencyKey;

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public List<String> getHeaders() {
        return headers;
    }

    public void setHeaders(List<String> headers) {
        this.headers = headers;
    }

    public List<Map<String, String>> getRows() {
        return rows == null ? List.of() : rows;
    }

    public void setRows(List<Map<String, String>> rows) {
        this.rows = rows == null ? new ArrayList<>() : rows;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getLicense() {
        return license;
    }

    public void setLicense(String license) {
        this.license = license;
    }

    public String getDelimiter() {
        return delimiter;
    }

    public void setDelimiter(String delimiter) {
        this.delimiter = delimiter;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    /** 统一后的行访问：键做表头归一（小写 + 别名映射），缺失键返回 null。 */
    public List<Map<String, String>> normalizedRows() {
        List<Map<String, String>> normalized = new ArrayList<>();
        for (Map<String, String> row : getRows()) {
            Map<String, String> target = new LinkedHashMap<>();
            if (row != null) {
                for (Map.Entry<String, String> entry : row.entrySet()) {
                    target.put(com.pcb.leadintelligence.crm.domain.ContactEnums.normalizeHeader(entry.getKey()),
                            entry.getValue());
                }
            }
            normalized.add(target);
        }
        return normalized;
    }
}
