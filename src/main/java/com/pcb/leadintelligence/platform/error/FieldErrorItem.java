package com.pcb.leadintelligence.platform.error;

/**
 * 字段级错误明细，对应契约 {@code details.fieldErrors[]} 的元素
 * {@code {field, errorKey, message}}。
 *
 * <p>字段级 {@code errorKey} 有两个来源，前端都按「绑到具体输入框」使用：
 * <ul>
 *   <li><b>校验词汇</b>（{@code REQUIRED}、{@code INVALID_FORMAT}、{@code OUT_OF_RANGE} 等）：
 *       由 Bean Validation 的约束代码归类而来，描述「这个值本身哪里不对」；</li>
 *   <li><b>传输层键</b>（{@code UNSUPPORTED_SORT}、{@code UNSUPPORTED_FILTER}）：
 *       直接沿用 {@link ErrorKey} 的枚举名，与契约里 {@code unsupportedSort} /
 *       {@code unsupportedFilter} 两个示例一致——熟练客户端只需认外层 {@code details.errorKey}
 *       就能分支，字段级条目只是把「哪个参数、允许什么」说清楚。</li>
 * </ul>
 * 这两套词汇不冲突：同一个字段在一个响应里只会出现一条，且外层 {@code details.errorKey}
 * 始终存在，前端无需猜。
 */
public record FieldErrorItem(String field, String errorKey, String message) {

    public static final String REQUIRED = "REQUIRED";
    public static final String INVALID_FORMAT = "INVALID_FORMAT";
    public static final String OUT_OF_RANGE = "OUT_OF_RANGE";
    public static final String INVALID_DATE = "INVALID_DATE";
    public static final String INVALID_VALUE = "INVALID_VALUE";

    /** 字段级沿用传输层键时的取值：排序参数不被白名单接受。 */
    public static final String UNSUPPORTED_SORT = ErrorKey.UNSUPPORTED_SORT.name();

    /** 字段级沿用传输层键时的取值：枚举型筛选值不被接受。 */
    public static final String UNSUPPORTED_FILTER = ErrorKey.UNSUPPORTED_FILTER.name();

    /**
     * 把 Bean Validation 的约束代码归一到字段级词汇。只做归类，不改写 message。
     */
    public static String classify(String constraintCode) {
        if (constraintCode == null) {
            return INVALID_VALUE;
        }
        return switch (constraintCode) {
            case "NotBlank", "NotNull", "NotEmpty" -> REQUIRED;
            case "Email", "Pattern", "URL", "Size", "Length", "Digits" -> INVALID_FORMAT;
            case "Min", "Max", "DecimalMin", "DecimalMax", "Range", "Positive", "PositiveOrZero",
                 "Negative", "NegativeOrZero" -> OUT_OF_RANGE;
            case "Past", "PastOrPresent", "Future", "FutureOrPresent" -> INVALID_DATE;
            default -> INVALID_VALUE;
        };
    }
}
