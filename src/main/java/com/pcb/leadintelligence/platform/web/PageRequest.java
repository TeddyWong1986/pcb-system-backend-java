package com.pcb.leadintelligence.platform.web;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.error.PageLimits;

import java.util.List;

/**
 * 解析后的分页请求：{@code page} 从 1 起、{@code size} 默认 20、上限 100（{@code D-M1-10}）。
 *
 * <p>越界一律 {@code 422 / PAGE_SIZE_EXCEEDED}，不做静默夹取：前端传了 {@code size=100000}
 * 说明它想「全量拉取」，静默改成 100 会让它以为拿到了全部数据（那是更坏的结果）。契约要求在 M1
 * 内消除这类调用（{@code D-M1-12}），所以宁可让请求显式失败。
 */
public record PageRequest(int page, int size, SortWhitelist.Sort sort) {

    public static PageRequest of(Integer page, Integer size, SortWhitelist.Sort sort) {
        int resolvedPage = page == null ? PageLimits.MIN_PAGE : page;
        int resolvedSize = size == null ? PageLimits.DEFAULT_SIZE : size;
        if (resolvedPage < PageLimits.MIN_PAGE) {
            throw new BusinessException(ErrorKey.PAGE_SIZE_EXCEEDED,
                    "page must be greater than or equal to " + PageLimits.MIN_PAGE,
                    ErrorDetails.of(ErrorKey.PAGE_SIZE_EXCEEDED.name(),
                            List.of(new FieldErrorItem("page", FieldErrorItem.OUT_OF_RANGE,
                                    "page must be greater than or equal to " + PageLimits.MIN_PAGE))));
        }
        if (resolvedSize < PageLimits.MIN_SIZE || resolvedSize > PageLimits.MAX_SIZE) {
            // 契约 pageSizeExceeded 示例：details.{errorKey,maxSize}。上限值必须随响应给出，
            // 否则前端只能硬编码 100，服务端调上限时两边会静默不一致。
            throw new BusinessException(ErrorKey.PAGE_SIZE_EXCEEDED,
                    "Requested page size exceeds the limit of " + PageLimits.MAX_SIZE + ".",
                    ErrorDetails.Builder.key(ErrorKey.PAGE_SIZE_EXCEEDED.name())
                            .fieldErrors(List.of(new FieldErrorItem("size", FieldErrorItem.OUT_OF_RANGE,
                                    "size must be between " + PageLimits.MIN_SIZE + " and "
                                            + PageLimits.MAX_SIZE)))
                            .put("maxSize", PageLimits.MAX_SIZE)
                            .build());
        }
        return new PageRequest(resolvedPage, resolvedSize, sort);
    }

    /** 偏移量，供 SQL LIMIT/OFFSET 使用。 */
    public long offset() {
        return (long) (page - 1) * size;
    }
}
