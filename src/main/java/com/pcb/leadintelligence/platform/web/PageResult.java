package com.pcb.leadintelligence.platform.web;

import java.util.ArrayList;
import java.util.List;

/**
 * 分页响应 {@code {records, total, page, size}}，可附带各列表自己的 {@code stats} 扩展
 * （{@code API-CONTRACT.md} §1「支持现有页面的显式 stats 扩展」）。
 *
 * <p>空集合永远是 {@code []} 而不是 {@code null}：Vue 的表格组件直接 {@code v-for} 遍历 {@code records}，
 * {@code null} 会变成渲染期异常而不是空状态。总数 0 与「第 3 页但只有 2 条」是两种不同的合法结果，
 * 这里只负责如实回显。
 */
public class PageResult<T> {

    private final List<T> records;
    private final long total;
    private final int page;
    private final int size;
    private final Object stats;

    public PageResult(List<T> records, long total, int page, int size, Object stats) {
        this.records = records == null ? List.of() : List.copyOf(records);
        this.total = total;
        this.page = page;
        this.size = size;
        this.stats = stats;
    }

    public static <T> PageResult<T> of(List<T> records, long total, PageRequest request) {
        return new PageResult<>(records, total, request.page(), request.size(), null);
    }

    public static <T> PageResult<T> withStats(List<T> records, long total, PageRequest request, Object stats) {
        return new PageResult<>(records, total, request.page(), request.size(), stats);
    }

    /** 由完整集合切出当前页，只为测试夹具与内存实现服务，业务查询请直接用 SQL 分页。 */
    public static <T> PageResult<T> slice(List<T> all, PageRequest request) {
        List<T> source = all == null ? List.of() : all;
        int from = (int) Math.min((long) Math.max(0, request.page() - 1) * request.size(), source.size());
        int to = Math.min(from + request.size(), source.size());
        List<T> window = new ArrayList<>(source.subList(from, to));
        return new PageResult<>(window, source.size(), request.page(), request.size(), null);
    }

    public List<T> getRecords() {
        return records;
    }

    public long getTotal() {
        return total;
    }

    public int getPage() {
        return page;
    }

    public int getSize() {
        return size;
    }

    public Object getStats() {
        return stats;
    }
}
