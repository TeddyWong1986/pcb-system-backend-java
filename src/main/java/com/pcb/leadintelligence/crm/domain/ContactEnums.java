package com.pcb.leadintelligence.crm.domain;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 联系人冻结枚举与派生规则（契约 {@code ContactSource}/{@code Contactability}/
 * {@code EmailVerificationStatus}，M1-CONTRACT-FREEZE §4.3）。
 *
 * <p>联系资格（contactability）由后端计算，判定顺序与 Vue Mock 一致：
 * 归档 → {@code ARCHIVED}；公司 DO_NOT_CONTACT → {@code BLOCKED}；
 * 无邮箱 → {@code NO_EMAIL}；邮箱状态 UNSUBSCRIBED/BOUNCED/INVALID → {@code BLOCKED}；
 * UNVERIFIED → {@code UNVERIFIED}；其余 {@code OK}。
 */
public final class ContactEnums {

    private ContactEnums() {
    }

    /** 联系人来源（4 值冻结）。 */
    public enum ContactSource {
        WEBSITE("Company website contact page"),
        CSV_IMPORT("File import"),
        MANUAL("Manual entry"),
        EXHIBITION("Trade show (business card)");

        private final String label;

        ContactSource(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Set<String> names() {
            return Arrays.stream(values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
        }

        public static String labelOf(String value) {
            if (value == null) {
                return null;
            }
            for (ContactSource source : values()) {
                if (source.name().equals(value)) {
                    return source.label;
                }
            }
            return value;
        }
    }

    /** 邮箱校验状态（5 值冻结）；无邮箱为 {@code null}（D-M1-09）。 */
    public enum EmailVerificationStatus {
        VALID, UNVERIFIED, INVALID, BOUNCED, UNSUBSCRIBED;

        /** 手工录入允许设置的值：BOUNCED/UNSUBSCRIBED 由投递回执推导，手工设置返回 409 STATE_CONFLICT。 */
        public static final Set<String> MANUAL_WRITABLE = Set.of("VALID", "UNVERIFIED", "INVALID");

        public static Set<String> names() {
            return Arrays.stream(values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
        }
    }

    /** 联系资格（5 值，后端计算，只读）。 */
    public enum Contactability {
        OK, UNVERIFIED, BLOCKED, NO_EMAIL, ARCHIVED;

        /**
         * 计算联系资格（M1-CONTRACT-FREEZE §4.3 冻结顺序）。
         *
         * @param archived       联系人是否已归档
         * @param companyLeadStatus 所属公司 lead_status
         * @param email          邮箱（null/空白表示无邮箱）
         * @param emailStatus    邮箱校验状态
         */
        public static Contactability of(boolean archived, String companyLeadStatus, String email,
                                        String emailStatus) {
            if (archived) {
                return ARCHIVED;
            }
            if ("DO_NOT_CONTACT".equals(companyLeadStatus)) {
                return BLOCKED;
            }
            if (email == null || email.isBlank()) {
                return NO_EMAIL;
            }
            if ("UNSUBSCRIBED".equals(emailStatus) || "BOUNCED".equals(emailStatus)
                    || "INVALID".equals(emailStatus)) {
                return BLOCKED;
            }
            if ("UNVERIFIED".equals(emailStatus)) {
                return UNVERIFIED;
            }
            return OK;
        }
    }

    /** 常用职位清单（Vue {@code CRM_TITLES}）；{@code OTHER} 表示不在清单内的任意职位。 */
    public static final List<String> JOB_TITLES = List.of(
            "Purchasing Manager", "Procurement Manager", "Purchasing Director", "Supply Chain Manager",
            "Sourcing Manager", "Hardware Engineer", "Engineering Manager", "CEO / Founder");

    /** 筛选值 {@code OTHER}：jobTitle 不在 {@link #JOB_TITLES} 内。 */
    public static final String JOB_TITLE_OTHER = "OTHER";

    /** 列表筛选的邮箱状态额外取值 {@code NONE}：无邮箱。 */
    public static final String STATUS_NONE = "NONE";

    /** 邮箱状态筛选允许值 = 5 个枚举 + {@code NONE}。 */
    public static final Set<String> EMAIL_STATUS_FILTERS = Set.of(
            "VALID", "UNVERIFIED", "INVALID", "BOUNCED", "UNSUBSCRIBED", STATUS_NONE);

    /** contactability 筛选允许值。 */
    public static final Set<String> CONTACTABILITY_FILTERS =
            Arrays.stream(Contactability.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /** 契约 {@code ContactSortParam} 的 6 个字段（方向由请求给出）。 */
    public static final Set<String> SORT_FIELDS =
            Set.of("fullName", "companyName", "jobTitle", "email", "emailStatus", "source");

    /**
     * 简单邮箱格式校验：契约用 {@code format: email}，这里用与 Bean Validation 等价的宽松正则，
     * 避免把合法的国际化邮箱误判为非法。
     */
    private static final java.util.regex.Pattern EMAIL_PATTERN =
            java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    public static boolean isValidEmail(String email) {
        return email != null && EMAIL_PATTERN.matcher(email).matches();
    }

    /** 冻结的 LinkedIn 个人/公司主页前缀（M1-CONTRACT-FREEZE §4.3）。 */
    private static final java.util.regex.Pattern LINKEDIN_PATTERN =
            java.util.regex.Pattern.compile("^https://(www\\.)?linkedin\\.com/(in|company)/");

    public static boolean isValidLinkedinUrl(String url) {
        return url != null && LINKEDIN_PATTERN.matcher(url).matches();
    }

    /** CSV 表头（冻结 snake_case，M1-CONTRACT-FREEZE §4.3）。 */
    public static final List<String> CSV_COLUMNS = List.of(
            "company_domain", "full_name", "first_name", "last_name", "email",
            "job_title", "department", "phone");

    /** 表头别名 → 冻结列名（Vue {@code CONTACT_IMPORT_ALIASES}）。 */
    private static final Map<String, String> CSV_ALIASES = aliasMap();

    private static Map<String, String> aliasMap() {
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put("name", "full_name");
        aliases.put("domain", "company_domain");
        aliases.put("website", "company_domain");
        aliases.put("company_website", "company_domain");
        aliases.put("title", "job_title");
        aliases.put("position", "job_title");
        aliases.put("mail", "email");
        aliases.put("e_mail", "email");
        return Map.copyOf(aliases);
    }

    /** 表头归一：去空白、小写，别名映射到冻结列名；未知表头原样返回（便于报告未识别列）。 */
    public static String normalizeHeader(String header) {
        if (header == null) {
            return "";
        }
        String normalized = header.trim().toLowerCase(Locale.ROOT);
        return CSV_ALIASES.getOrDefault(normalized, normalized);
    }

    /**
     * 公式注入检测（CSV 冻结语义）：以 {@code =} 或 {@code @} 开头，或以 {@code +}/{@code -}
     * 开头且第二个字符不是数字，视为公式样值，该列判非法。
     */
    public static boolean isFormulaLike(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '@') {
            return true;
        }
        if (first == '+' || first == '-') {
            return value.length() < 2 || !Character.isDigit(value.charAt(1));
        }
        return false;
    }
}
