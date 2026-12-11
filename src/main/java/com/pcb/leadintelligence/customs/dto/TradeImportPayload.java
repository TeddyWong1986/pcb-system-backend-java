package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code TradeImportPayload}：CSV 预检与批量导入的请求体。
 *
 * <p>必填（契约 required）：{@code fileName}、{@code rows}、{@code source}、{@code license}。
 * 服务端只处理 {@code rows} 内容，**不读取任何本地文件路径**。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeImportPayload {

    @jakarta.validation.constraints.NotBlank(message = "fileName is required")
    @jakarta.validation.constraints.Size(max = 255)
    private String fileName;

    private List<String> headers;

    private List<Map<String, String>> rows = new ArrayList<>();

    @jakarta.validation.constraints.NotBlank(message = "source is required")
    private String source;

    @jakarta.validation.constraints.NotBlank(message = "license is required")
    @jakarta.validation.constraints.Size(min = 1, max = 255)
    private String license;

    private String delimiter;

    private String idempotencyKey;

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public List<String> getHeaders() { return headers; }
    public void setHeaders(List<String> headers) { this.headers = headers; }
    public List<Map<String, String>> getRows() { return rows == null ? List.of() : rows; }
    public void setRows(List<Map<String, String>> rows) { this.rows = rows == null ? new ArrayList<>() : rows; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getLicense() { return license; }
    public void setLicense(String license) { this.license = license; }
    public String getDelimiter() { return delimiter; }
    public void setDelimiter(String delimiter) { this.delimiter = delimiter; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
}
