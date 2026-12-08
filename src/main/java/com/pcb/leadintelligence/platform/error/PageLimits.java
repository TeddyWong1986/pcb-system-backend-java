package com.pcb.leadintelligence.platform.error;

/**
 * 契约 §1.3 的分页参数与排序语法常量，供解析器与 OpenAPI 描述共用。
 *
 * <p>把数字集中在这里的目的：{@code page}/{@code size} 的边界在冻结记录里被反复引用
 * （D-M1-10），散落在各处会出现「校验 100、文档写 1000」这类漂移。
 */
public final class PageLimits {

    /** 页码从 1 起。 */
    public static final int MIN_PAGE = 1;

    public static final int DEFAULT_SIZE = 20;
    public static final int MIN_SIZE = 1;
    public static final int MAX_SIZE = 100;

    /** {@code sort=field,asc|desc}。 */
    public static final String SORT_ASC = "asc";
    public static final String SORT_DESC = "desc";

    private PageLimits() {
    }
}
