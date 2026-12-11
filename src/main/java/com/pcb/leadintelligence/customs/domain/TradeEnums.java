package com.pcb.leadintelligence.customs.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 海关交易冻结枚举与派生规则（契约 PcbRelevance / LinkedBy / Currency）。
 *
 * <p>PCB 相关性按 HS 前缀判定（与 Vue Mock 一致）：
 * <ul>
 *   <li>{@code 8534*} → {@code PCB_HS}（印制电路板）</li>
 *   <li>{@code 8473*} → {@code VERIFY}（电子设备，需核实是否含 PCB）</li>
 *   <li>其余 → {@code NOT_PCB}</li>
 * </ul>
 * 不把泛电子产品采购全部判 PCB（DATA-SOURCE §5）。
 */
public final class TradeEnums {

    private TradeEnums() {
    }

    /** PCB 相关性（3 值冻结）。 */
    public enum PcbRelevance {
        PCB_HS("PCB HS code"),
        VERIFY("Needs verification"),
        NOT_PCB("Not PCB");

        private final String label;

        PcbRelevance(String label) {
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
            for (PcbRelevance relevance : values()) {
                if (relevance.name().equals(value)) {
                    return relevance.label();
                }
            }
            return value;
        }

        /**
         * 按 HS 编码前缀判定 PCB 相关性。
         *
         * @param hsCode 已清洗的 HS 编码（4-10 位数字）
         */
        public static PcbRelevance of(String hsCode) {
            if (hsCode == null || hsCode.length() < 4) {
                return NOT_PCB;
            }
            String prefix4 = hsCode.substring(0, 4);
            if ("8534".equals(prefix4)) {
                return PCB_HS;
            }
            if ("8473".equals(prefix4)) {
                return VERIFY;
            }
            return NOT_PCB;
        }
    }

    /** 关联来源（2 值冻结 + null）。 */
    public enum LinkedBy {
        IMPORTER_DOMAIN("Domain match"),
        MANUAL("Manual link");

        private final String label;

        LinkedBy(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Set<String> names() {
            return Arrays.stream(values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
        }
    }

    /** 币种（5 值冻结，与 Vue {@code Currency} 一致）。 */
    public enum Currency {
        USD("US Dollar"),
        EUR("Euro"),
        GBP("British Pound"),
        CNY("Chinese Yuan"),
        JPY("Japanese Yen");

        private final String label;

        Currency(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Set<String> names() {
            return Arrays.stream(values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
        }

        /** 币种校验：3 位大写字母；未知币种不拒绝但保留原值（DATA-SOURCE §5：原始币种保留）。 */
        public static boolean isValid(String code) {
            return code != null && code.matches("^[A-Z]{3}$");
        }

        public static String normalize(String code) {
            return code == null ? null : code.trim().toUpperCase(Locale.ROOT);
        }
    }
}
