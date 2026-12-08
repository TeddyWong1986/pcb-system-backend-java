package com.pcb.leadintelligence.platform.web;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.error.PageLimits;
import com.pcb.leadintelligence.platform.web.ErrorDetails;

import java.util.Arrays;

/**
 * 某个列表端点允许的排序字段白名单（{@code D-M1-13}～{@code D-M1-15}）。
 *
 * <p>白名单是**契约的一部分**：字段名进 OpenAPI 枚举，未知字段返回
 * {@code 422 / UNSUPPORTED_SORT}。这里不允许接收任意字符串后拼进 SQL——那样即使 MyBatis-Plus
 * 做了转义，也会把「字段不存在」变成数据库异常（500）而不是可判定的 422。
 */
public final class SortWhitelist {

    private final String[] fields;
    private final String defaultSort;

    private SortWhitelist(String defaultSort, String... fields) {
        this.fields = fields.clone();
        this.defaultSort = defaultSort;
    }

    public static SortWhitelist of(String defaultSort, String... fields) {
        if (defaultSort == null || !contains(fields, defaultSort)) {
            throw new IllegalArgumentException("默认排序字段必须在白名单内：" + defaultSort);
        }
        return new SortWhitelist(defaultSort, fields);
    }

    public String[] fields() {
        return fields.clone();
    }

    public String defaultSort() {
        return defaultSort;
    }

    public boolean allows(String field) {
        return contains(fields, field);
    }

    /**
     * 解析 {@code sort} 查询参数。
     *
     * <p>语法 {@code field} 或 {@code field,asc|desc}；缺省用 {@link #defaultSort()}。
     * 空字符串按「未传」处理（契约：空字符串参数一律视为未传）。方向非法与字段未知都归到
     * {@code UNSUPPORTED_SORT}，避免前端拿到两种截然不同的失败形态。
     */
    public Sort parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return parseDefault(defaultSort);
        }
        String value = raw.trim();
        String[] parts = value.split(",", -1);
        if (parts.length > 2) {
            throw unsupported(value);
        }
        String field = parts[0].trim();
        if (!allows(field)) {
            throw unsupported(value);
        }
        Direction direction = Direction.ASC;
        if (parts.length == 2) {
            String rawDirection = parts[1].trim().toLowerCase(java.util.Locale.ROOT);
            if (PageLimits.SORT_ASC.equals(rawDirection)) {
                direction = Direction.ASC;
            } else if (PageLimits.SORT_DESC.equals(rawDirection)) {
                direction = Direction.DESC;
            } else {
                throw unsupported(value);
            }
        }
        if (field.isEmpty()) {
            // "field" 段为空（如 ",asc"）说明前端拼串出错，不能当成默认排序悄悄放过。
            throw unsupported(value);
        }
        return new Sort(field, direction);
    }

    private Sort parseDefault(String value) {
        String[] parts = value.split(",");
        Direction direction = parts.length > 1 && PageLimits.SORT_DESC.equalsIgnoreCase(parts[1].trim())
                ? Direction.DESC
                : Direction.ASC;
        return new Sort(parts[0], direction);
    }

    /**
     * 未知字段/非法方向统一映射为 {@code 422 / UNSUPPORTED_SORT}。
     *
     * <p>形状按契约 {@code unsupportedSort} 示例：{@code details.fieldErrors[]} 里一条
     * {@code {field:"sort", errorKey:"UNSUPPORTED_SORT", message:"allowed fields are a,b,c"}}。
     * 不在 {@code details} 顶层另挂 {@code sort}/{@code allowed}：那会让同一个语义在契约里
     * 出现两种形状，前端就得写两套解析。
     */
    private BusinessException unsupported(String value) {
        String message = "allowed fields are " + String.join(",", fields);
        return new BusinessException(ErrorKey.UNSUPPORTED_SORT,
                message,
                ErrorDetails.of(ErrorKey.UNSUPPORTED_SORT.name(),
                        java.util.List.of(new FieldErrorItem("sort",
                                FieldErrorItem.UNSUPPORTED_SORT, message))));
    }

    private static boolean contains(String[] fields, String field) {
        return Arrays.asList(fields).contains(field);
    }

    public enum Direction {
        ASC("asc"),
        DESC("desc");

        private final String sql;

        Direction(String sql) {
            this.sql = sql;
        }

        public String sql() {
            return sql;
        }
    }

    public record Sort(String field, Direction direction) {

        public String sqlKeyword() {
            return direction.sql();
        }
    }
}
