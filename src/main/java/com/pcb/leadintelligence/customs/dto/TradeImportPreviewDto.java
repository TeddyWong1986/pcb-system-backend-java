package com.pcb.leadintelligence.customs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code TradeImportPreview}：预检结果（契约 TradeImportPreview）。
 * 不写任何数据——只逐行校验并返回统计与样本。
 *
 * <p>统计口径与正式导入一致：{@code valid = linked + unlinked}，
 * {@code invalid} 逐行给出拒绝原因，{@code warnings} 逐行给出「已保留但不参与聚合」的提示
 * （数量缺单位、HS 非 PCB）。未知金额不补 0。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class TradeImportPreviewDto {

    private int rows;
    private int valid;
    private int linked;
    private int unlinked;
    private List<TradeImportIssueDto> invalid = List.of();
    private List<TradeImportIssueDto> warnings = List.of();
    private List<TradeImportSampleDto> sample = List.of();

    public TradeImportPreviewDto() {
    }

    public TradeImportPreviewDto(int rows, int valid, int linked, int unlinked,
                                 List<TradeImportIssueDto> invalid,
                                 List<TradeImportIssueDto> warnings,
                                 List<TradeImportSampleDto> sample) {
        this.rows = rows;
        this.valid = valid;
        this.linked = linked;
        this.unlinked = unlinked;
        this.invalid = invalid == null ? List.of() : invalid;
        this.warnings = warnings == null ? List.of() : warnings;
        this.sample = sample == null ? List.of() : sample;
    }

    public int getRows() { return rows; }
    public int getValid() { return valid; }
    public int getLinked() { return linked; }
    public int getUnlinked() { return unlinked; }
    public List<TradeImportIssueDto> getInvalid() { return invalid; }
    public List<TradeImportIssueDto> getWarnings() { return warnings; }
    public List<TradeImportSampleDto> getSample() { return sample; }
}
