package com.pcb.leadintelligence.sales.support;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.SortWhitelist;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 销售模块公共校验与口径（J22）。
 *
 * <p>集中在这里的三个理由：
 * <ol>
 *   <li>商机/RFQ/报价共用同一套币种、阶段与日期解析，各写一份必然漂移；</li>
 *   <li>错误形状必须一致（{@code 422 VALIDATION_FAILED + details.fieldErrors[]}），
 *       前端 {@code parseApiError} 只认一种；</li>
 *   <li>「未知估值 = null，绝不按 0」这条口径只能有一处实现，否则汇总会把未知算成 0。</li>
 * </ol>
 */
public final class SalesSupport {

    /** 与 PRD Sales 及 Vue {@code CURRENCIES} 一致的 5 个币种；汇总永远按币种分组。 */
    public static final List<String> CURRENCIES = List.of("USD", "EUR", "GBP", "CNY", "JPY");

    /** 11 个商机阶段，顺序即看板列顺序。 */
    public static final List<String> STAGES = List.of(
            "NEW_LEAD", "CONTACTED", "REPLIED", "QUALIFIED", "RFQ_RECEIVED", "QUOTATION_SENT",
            "SAMPLE_REQUESTED", "SAMPLE_SENT", "NEGOTIATION", "WON", "LOST");

    private static final Map<String, String> STAGE_LABELS = Map.ofEntries(
            Map.entry("NEW_LEAD", "New Lead"),
            Map.entry("CONTACTED", "Contacted"),
            Map.entry("REPLIED", "Replied"),
            Map.entry("QUALIFIED", "Qualified"),
            Map.entry("RFQ_RECEIVED", "RFQ Received"),
            Map.entry("QUOTATION_SENT", "Quotation Sent"),
            Map.entry("SAMPLE_REQUESTED", "Sample Requested"),
            Map.entry("SAMPLE_SENT", "Sample Sent"),
            Map.entry("NEGOTIATION", "Negotiation"),
            Map.entry("WON", "Won"),
            Map.entry("LOST", "Lost"));

    /** 未结束阶段（管道汇总只看这些）。 */
    public static final Set<String> OPEN_STAGES = Set.of(
            "NEW_LEAD", "CONTACTED", "REPLIED", "QUALIFIED", "RFQ_RECEIVED", "QUOTATION_SENT",
            "SAMPLE_REQUESTED", "SAMPLE_SENT", "NEGOTIATION");

    /** 已结束阶段（重新打开必须给原因）。 */
    public static final Set<String> CLOSED_STAGES = Set.of("WON", "LOST");

    public static final List<String> RFQ_STATUSES =
            List.of("NEW", "REVIEWING", "QUOTED", "WON", "LOST", "CANCELLED");

    public static final List<String> QUOTATION_STATUSES =
            List.of("DRAFT", "SENT", "ACCEPTED", "REJECTED", "EXPIRED", "CANCELLED");

    public static final List<String> PRODUCTS = List.of("PCB", "PCBA", "PCB + PCBA");

    /** RFQ 合法状态迁移；终态没有出口（非法迁移返回 409）。 */
    private static final Map<String, Set<String>> RFQ_TRANSITIONS = Map.of(
            "NEW", Set.of("REVIEWING", "QUOTED", "WON", "LOST", "CANCELLED"),
            "REVIEWING", Set.of("QUOTED", "WON", "LOST", "CANCELLED"),
            "QUOTED", Set.of("WON", "LOST", "CANCELLED"),
            "WON", Set.of(),
            "LOST", Set.of(),
            "CANCELLED", Set.of());

    /** 报价合法状态迁移；{@code EXPIRED} 是派生状态，但允许从它转为接受/拒绝/取消。 */
    private static final Map<String, Set<String>> QUOTATION_TRANSITIONS = Map.of(
            "DRAFT", Set.of("SENT", "CANCELLED"),
            "SENT", Set.of("ACCEPTED", "REJECTED", "CANCELLED"),
            "EXPIRED", Set.of("ACCEPTED", "REJECTED", "CANCELLED"),
            "ACCEPTED", Set.of(),
            "REJECTED", Set.of(),
            "CANCELLED", Set.of());

    public static final SortWhitelist OPPORTUNITY_SORT = SortWhitelist.of("updatedAt",
            "id", "name", "value", "stage", "updatedAt", "createdAt", "lastActivityAt", "company");

    public static final SortWhitelist RFQ_SORT = SortWhitelist.of("receivedAt",
            "id", "product", "quantity", "status", "receivedAt", "company");

    public static final SortWhitelist QUOTATION_SORT = SortWhitelist.of("createdAt",
            "id", "product", "quantity", "unitPrice", "totalAmount", "validUntil", "status",
            "createdAt", "customer");

    private SalesSupport() {
    }

    public static String stageLabel(String stage) {
        return STAGE_LABELS.getOrDefault(stage, stage);
    }

    public static boolean stageAllowed(String stage) {
        return STAGES.contains(stage);
    }

    public static boolean rfqTransitionAllowed(String from, String to) {
        return RFQ_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static boolean quotationTransitionAllowed(String from, String to) {
        return QUOTATION_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /** 排序字段 → SQL 片段（仅白名单内的键，其余在 parse 阶段已是 422）。 */
    public static String orderBy(SortWhitelist.Sort sort, Map<String, String> columns, String tieBreaker) {
        String column = columns.get(sort.field());
        if (column == null) {
            throw new IllegalStateException("排序字段缺少 SQL 映射：" + sort.field());
        }
        return column + " " + sort.sqlKeyword() + ", " + tieBreaker;
    }

    // ------------------------------------------------------------------ 校验

    public static List<FieldErrorItem> errors() {
        return new java.util.ArrayList<>();
    }

    public static void reject(List<FieldErrorItem> errors, String field, String key, String message) {
        errors.add(new FieldErrorItem(field, key, message));
    }

    public static void throwIfInvalid(List<FieldErrorItem> errors) {
        if (errors.isEmpty()) {
            return;
        }
        throw new BusinessException(ErrorKey.VALIDATION_FAILED,
                "Some fields are invalid: " + errors.get(0).message(),
                ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name()).fieldErrors(errors).build());    }

    public static void invalid(String field, String key, String message) {
        throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                .fieldError(field, key, message).build(), message);
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String requireText(String value, int min, int max, String field) {
        String trimmed = trimToNull(value);
        if (trimmed == null || trimmed.length() < min) {
            invalid(field, FieldErrorItem.REQUIRED,
                    field + " is required and must be at least " + min + " characters");
        }
        if (trimmed.length() > max) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE,
                    field + " must be at most " + max + " characters");
        }
        return trimmed;
    }

    public static String optionalText(String value, int max, String field) {
        String trimmed = trimToNull(value);
        if (trimmed != null && trimmed.length() > max) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE,
                    field + " must be at most " + max + " characters");
        }
        return trimmed;
    }

    public static String requireCurrency(String value) {
        String currency = value == null ? null : value.trim().toUpperCase(Locale.ROOT);
        if (currency == null || !CURRENCIES.contains(currency)) {
            invalid("currency", FieldErrorItem.INVALID_VALUE,
                    "currency must be one of " + String.join(", ", CURRENCIES));
        }
        return currency;
    }

    public static LocalDate parseDate(String value, String field) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException ex) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE, field + " must be a valid date (YYYY-MM-DD)");
            return null;
        }
    }

    /** 金额：非负、最多两位小数；未知估值用 null 表示，不填 0。 */
    public static BigDecimal optionalMoney(BigDecimal value, String field) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE, field + " must be zero or greater");
        }
        if (value.compareTo(new BigDecimal("10000000000")) > 0) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE, field + " must not exceed 10000000000");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    /** 单价：非负，保留 4 位（PCB 常按 0.0012 计价）。 */
    public static BigDecimal requireUnitPrice(BigDecimal value) {
        if (value == null) {
            invalid("unitPrice", FieldErrorItem.REQUIRED, "unitPrice is required");
        }
        if (value.signum() < 0) {
            invalid("unitPrice", FieldErrorItem.OUT_OF_RANGE, "unitPrice must be zero or greater");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    /** 单价 × 数量，按 2 位四舍五入（与前端显示口径一致）。 */
    public static BigDecimal totalOf(BigDecimal unitPrice, int quantity) {
        return unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
    }

    public static int requirePositiveInt(Integer value, int max, String field) {
        if (value == null || value < 1) {
            invalid(field, FieldErrorItem.REQUIRED, field + " is required and must be at least 1");
        }
        if (value > max) {
            invalid(field, FieldErrorItem.OUT_OF_RANGE, field + " must be at most " + max);
        }
        return value;
    }

    public static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    public static long epochMillis(OffsetDateTime value) {
        return value == null ? 0L : value.toInstant().toEpochMilli();
    }

    public static Long epochMillisOrNull(OffsetDateTime value) {
        return value == null ? null : value.toInstant().toEpochMilli();
    }

    public static String dateText(LocalDate value) {
        return value == null ? null : value.toString();
    }

    public static boolean isPast(LocalDate value) {
        return value != null && value.isBefore(LocalDate.now(ZoneOffset.UTC));
    }
}
