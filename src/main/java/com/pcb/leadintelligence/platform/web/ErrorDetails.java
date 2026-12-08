package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 错误详情（D-M1-24）：{@code errorKey} 必有，{@code fieldErrors} 仅字段级错误时出现，其余键按需扩展。
 *
 * <p>为什么保留 {@code Map} 而不是为每种错误建一个 record：错误详情天然是开放的（今天的
 * {@code currentVersion}、明天的 {@code existingCompanyId}），逐一建类型会让 {@code ApiExceptionHandler}
 * 里出现一长串分支。这里用 {@link Builder} 收口，键序稳定，测试可以整段比对。
 *
 * <p>{@code extras} 用 {@link JsonAnyGetter} **平铺**到 {@code details} 顶层，而不是嵌成
 * {@code details.extras.xxx}：契约写的是「{@code details.errorKey} 加上按需扩展的键」，
 * 多一层会让前端的类型守卫失效。
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ErrorDetails(String errorKey,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldErrorItem> fieldErrors,
                           @JsonAnyGetter Map<String, Object> extras) {

    public ErrorDetails {
        fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
        // 用 LinkedHashMap 拷贝而非 Map.copyOf：后者不保证迭代顺序，会让同一错误在不同 JVM 运行下
        // 序列化出不同键序，破坏「错误体逐字节可对比」这一契约测试前提。
        extras = extras == null || extras.isEmpty()
                ? Map.of()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(extras));
    }

    public static ErrorDetails of(String errorKey) {
        return new ErrorDetails(errorKey, List.of(), Map.of());
    }

    public static ErrorDetails of(String errorKey, List<FieldErrorItem> fieldErrors) {
        return new ErrorDetails(errorKey, fieldErrors, Map.of());
    }

    /** 纯扩展键（如 {@code sort}、{@code size}）的错误详情，保留写入顺序。 */
    public static ErrorDetails of(String errorKey, Map<String, Object> extras) {
        return new ErrorDetails(errorKey, List.of(),
                extras == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(extras)));
    }

    public static Builder builder(String errorKey) {
        return new Builder(errorKey);
    }

    /** 按写入顺序序列化，保证同一错误在不同请求下的 JSON 完全一致（便于契约比对）。 */
    public static final class Builder {

        private final String errorKey;
        private final List<FieldErrorItem> fieldErrors = new ArrayList<>();
        private final Map<String, Object> extras = new LinkedHashMap<>();

        private Builder(String errorKey) {
            this.errorKey = errorKey;
        }

        public static Builder key(String errorKey) {
            return new Builder(errorKey);
        }

        public Builder fieldErrors(List<FieldErrorItem> items) {
            if (items != null) {
                this.fieldErrors.addAll(items);
            }
            return this;
        }

        public Builder fieldError(String field, String fieldKey, String message) {
            this.fieldErrors.add(new FieldErrorItem(field, fieldKey, message));
            return this;
        }

        public Builder put(String key, Object value) {
            if (value != null) {
                this.extras.put(key, value);
            }
            return this;
        }

        public ErrorDetails build() {
            return new ErrorDetails(errorKey, fieldErrors, extras);
        }
    }
}
