package com.pcb.leadintelligence.crm.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * CRM 冻结枚举与派生映射（{@code contracts/openapi/pcb-v1.yaml}、{@code D-M1-28}、TBD-18）。
 *
 * <p>枚举值集合是契约的一部分：{@code LeadStatus} 13 值、{@code SourceType} 8 值、
 * {@code Currency} 5 值、{@code LeadGrade} A–D（未评级为 {@code null}，筛选值 {@code UNKNOWN}）。
 * 非法值在接口层翻译成 422，不进数据库（数据库另有 CHECK 兜底）。
 */
public final class LeadEnums {

    private LeadEnums() {
    }

    /** 商机状态（13 值冻结）。 */
    public enum LeadStatus {
        NEW, VERIFIED, QUALIFIED, CONTACTED, REPLIED, INTERESTED,
        QUOTATION, SAMPLE, NEGOTIATION, WON, LOST, NURTURE, DO_NOT_CONTACT
    }

    /** 数据来源类型（8 值冻结）。 */
    public enum SourceType {
        GOOGLE, CUSTOMS, LINKEDIN, WEBSITE, B2B, EXHIBITION, CSV_IMPORT, MANUAL
    }

    /** 支持的币种（5 值冻结）。 */
    public enum Currency {
        USD, EUR, GBP, CNY, JPY
    }

    /** 评级 A–D；{@code null} 表示未评级。 */
    public enum Grade {
        A, B, C, D
    }

    /** 时间线分类（7 类冻结）。 */
    public enum TimelineCategory {
        DISCOVERY("Discovery"), CRM("CRM"), TRADE("Trade"), EMAIL("Email"),
        FOLLOWUP("Follow-up"), AI("AI"), SALES("Sales");

        private final String label;

        TimelineCategory(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 主路径阶段标签（8 段，TBD-18 冻结）。 */
    public static final List<String> STAGES = List.of(
            "New", "Verified", "Qualified", "Contacted", "Interested", "Quotation", "Negotiation", "Won");

    /** 合法 LeadStatus 值集合（接口层校验用）。 */
    public static final Set<String> LEAD_STATUSES = Arrays.stream(LeadStatus.values())
            .map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /** 合法 SourceType 值集合。 */
    public static final Set<String> SOURCES = Arrays.stream(SourceType.values())
            .map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /** 合法 Currency 值集合。 */
    public static final Set<String> CURRENCIES = Arrays.stream(Currency.values())
            .map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /** 合法 LeadGrade 值集合（未评级为 null，筛选值 UNKNOWN）。 */
    public static final Set<String> LEAD_GRADES = Arrays.stream(Grade.values())
            .map(Enum::name).collect(Collectors.toUnmodifiableSet());

    private static final String MAPPING_NOTE = "leadStatus -> stage, TBD-18 frozen";

    /**
     * 状态 → 主路径下标（{@code reached}）。
     *
     * <p>映射依据 TBD-18：{@code REPLIED} 与 {@code CONTACTED} 同处第 3 段，
     * {@code SAMPLE} 与 {@code QUOTATION} 同处第 5 段；{@code LOST}/{@code NURTURE}/
     * {@code DO_NOT_CONTACT} 不在主路径上（{@code reached} 为 null、{@code offPath} 为该状态）。
     */
    public static Integer stageReached(String leadStatus) {
        if (leadStatus == null) {
            return null;
        }
        return switch (leadStatus) {
            case "NEW" -> 0;
            case "VERIFIED" -> 1;
            case "QUALIFIED" -> 2;
            case "CONTACTED", "REPLIED" -> 3;
            case "INTERESTED" -> 4;
            case "QUOTATION", "SAMPLE" -> 5;
            case "NEGOTIATION" -> 6;
            case "WON" -> 7;
            default -> null;
        };
    }

    /** 离主路径状态（{@code reached} 为 null 时才有意义）。 */
    public static String offPath(String leadStatus) {
        return switch (leadStatus) {
            case "LOST", "NURTURE", "DO_NOT_CONTACT" -> leadStatus;
            default -> null;
        };
    }

    public static String mappingNote() {
        return MAPPING_NOTE;
    }

    /** 来源展示名（英文回退，前端可本地化）。 */
    public static String sourceLabel(String source) {
        if (source == null) {
            return null;
        }
        return switch (source) {
            case "GOOGLE" -> "Google";
            case "CUSTOMS" -> "Customs";
            case "LINKEDIN" -> "LinkedIn";
            case "WEBSITE" -> "Website";
            case "B2B" -> "B2B";
            case "EXHIBITION" -> "Exhibition";
            case "CSV_IMPORT" -> "CSV Import";
            default -> "Manual";
        };
    }
}
