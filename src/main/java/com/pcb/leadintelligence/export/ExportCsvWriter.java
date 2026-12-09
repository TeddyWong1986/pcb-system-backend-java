package com.pcb.leadintelligence.export;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * CSV 写出器：UTF-8 BOM + 公式注入防护 + 全列双引号包裹（与前端 {@code utils/export.ts} 同规则）。
 *
 * <p>为什么 BOM：Excel 打开无 BOM 的 UTF-8 CSV 会把中文列名显示成乱码；加 {@code \uFEFF}
 * 后 Excel 直接识别 UTF-8。
 *
 * <p>公式防护：单元格以 {@code = + - @ TAB CR} 开头时前缀 {@code '}——Excel 把
 * {@code =cmd|...} 这类开头的内容当公式执行，前缀撇号让它退化为文本。前端
 * {@code downloadCsv} 已有同样规则，服务端导出与它保持一致（同一份规则两处实现，
 * 由导出测试同时验证两侧）。
 *
 * <p>分批写出：调用方逐批传入行，内存占用与总行数无关（API-CONTRACT「大分页」/ JAVA-DEVELOPMENT-INSTRUCTIONS
 * 「限量批次/游标式读取」）。
 */
@Component
public class ExportCsvWriter {

    // String.matches 是全串匹配，必须带 .* 才能只做前缀判定（否则 "=cmd..." 整体不匹配）。
    private static final String FORMULA_PREFIX_PATTERN = "^[=+\\-@\t\r].*";

    /** 写出表头 + 首批行；返回已写字节数（用于 Content-Length 之外的日志核对）。 */
    public void writeHeader(OutputStream out, List<String> columns) throws IOException {
        // UTF-8 BOM 必须按字节写：OutputStream.write(char) 只写低 8 位（0xFF），
        // 不是 EF BBBF，Excel 会认不出 UTF-8、中文列名乱码。
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        writeRow(out, columns.toArray(new String[0]));
    }

    /** 写出一批行（每行按 columns 顺序取值，键为列名）。 */
    public void writeRows(OutputStream out, List<String> columns, List<Map<String, Object>> rows)
            throws IOException {
        for (Map<String, Object> row : rows) {
            Object[] cells = new Object[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                cells[i] = row.get(columns.get(i));
            }
            writeRow(out, cells);
        }
    }

    /** 单行写出（CRLF 行尾，Excel 友好）。 */
    private void writeRow(OutputStream out, Object[] cells) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(quote(cellText(cells[i])));
        }        line.append("\r\n");
        out.write(line.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** 单元格序列化：null → 空；对象 → String.valueOf；公式防护。 */
    private String cellText(Object value) {
        if (value == null) {
            return "";
        }
        String text = value instanceof Boolean || value instanceof Number
                ? String.valueOf(value)
                : String.valueOf(value);
        return guardFormula(text);
    }

    /** 双引号包裹，内部引号翻倍。 */
    private String quote(String text) {
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /** 公式注入防护：以 = + - @ TAB CR 开头 → 前缀撇号。 */
    private String guardFormula(String text) {
        return text.matches(FORMULA_PREFIX_PATTERN) ? "'" + text : text;
    }
}
