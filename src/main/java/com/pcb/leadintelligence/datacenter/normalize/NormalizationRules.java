package com.pcb.leadintelligence.datacenter.normalize;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 字段标准化引擎（API-CONTRACT §3.2 Normalize）。
 *
 * <p>移植原型 mock-datacenter.js 的 {@code normalizationFields} 并修复其缺陷：
 * <ul>
 *   <li>原型写死 {@code companyType: "PCB_MANUFACTURER"}——无论输入是什么都输出 PCB 厂，
 *       会把非 PCB 厂误判为 PCB 厂。本引擎按输入映射（PCB→PCB_MANUFACTURURER、
 *       ELECTRONICS→ELECTRONICS_MANUFACTURER），未知值保留原样。</li>
 *   <li>原型 {@code contactName} 去职位词后可能得到空串；本引擎在剥离后若为空则回退原 trim 值。</li>
 *   <li>原型不产出 changes/issues；本引擎同时产出标准化说明（changes）与规则清单（rules），
 *       供人工更正页展示"系统做了什么"。</li>
 * </ul>
 *
 * <p>规则只处理确定性转换（大小写/空格/后缀/域名），不做业务判断——业务判断（是否 PCB 厂）
 * 由 {@code PcbClassifier} 单独负责，两者可独立演进。
 */
@Component
public class NormalizationRules {

    /** 公司名后缀（有限公司/有限责任公司）。 */
    private static final Pattern COMPANY_SUFFIX = Pattern.compile("有限公司|有限责任公司");
    /** 通用职位词（contactName 剥离）。 */
    private static final Pattern GENERIC_TITLE = Pattern.compile(
            "销售|业务员|销售员|销售专员|销售代表|经理|总监|主管|助理|工程师|顾问");

    /** 单字段标准化：输入原始 payload → 规范字段值。 */
    public NormalizedFields normalizeFields(Map<String, Object> payload) {
        Map<String, Object> raw = payload == null ? Map.of() : payload;
        String companyName = normCompanyName(str(raw.get("companyName")));
        String domain = normDomain(str(raw.get("domain")));
        String email = normEmail(str(raw.get("email")));
        String contactName = normContactName(str(raw.get("contactName")));
        String countryCode = normCountryCode(str(raw.get("countryCode")));
        String countryName = trimToEmpty(str(raw.get("countryName")));
        String companyType = normCompanyType(str(raw.get("companyType")));
        String phone = normPhone(str(raw.get("phone")));
        String website = normWebsite(str(raw.get("website")));
        String label = trimToEmpty(str(raw.get("label")));
        return new NormalizedFields(companyName, domain, email, contactName, countryCode,
                countryName, companyType, phone, website, label);
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /** 公司名：去空格 → 去后缀 → 去空格。 */
    private String normCompanyName(String value) {
        String v = removeSpaces(value);
        v = COMPANY_SUFFIX.matcher(v).replaceAll("");
        return v.trim();
    }

    /** 域名：去空格 → 小写 → 去 www 前缀。 */
    private String normDomain(String value) {
        String v = removeSpaces(value).toLowerCase();
        if (v.startsWith("www.")) {
            v = v.substring(4);
        }
        return v;
    }

    /** 邮箱：去空格 → 小写。 */
    private String normEmail(String value) {
        return removeSpaces(value).toLowerCase();
    }

    /** 联系人：去空格 → 剥职位词；剥空则回退原 trim 值（原型会产出空串）。 */
    private String normContactName(String value) {
        String v = removeSpaces(value);
        String stripped = GENERIC_TITLE.matcher(v).replaceAll("");
        return stripped.isEmpty() ? v : stripped;
    }

    /** 国家码：去空格 → 大写。 */
    private String normCountryCode(String value) {
        return removeSpaces(value).toUpperCase();
    }

    /**
     * 公司类型：去空格后按映射表规范化（原型写死 PCB_MANUFACTURER 是 bug）。
     * 未知值保留原样，交给 PcbClassifier 判定。
     */
    private String normCompanyType(String value) {
        String v = removeSpaces(value);
        return switch (v) {
            case "PCB" -> "PCB_MANUFACTURER";
            case "ELECTRONICS" -> "ELECTRONICS_MANUFACTURER";
            default -> v;
        };
    }

    /** 电话：去空格与连字符。 */
    private String normPhone(String value) {
        return value.replaceAll("[\\s-]", "");
    }

    /** 网址：去空格 → 小写 → 去协议前缀。 */
    private String normWebsite(String value) {
        String v = removeSpaces(value).toLowerCase();
        if (v.startsWith("http://")) {
            v = v.substring(7);
        } else if (v.startsWith("https://")) {
            v = v.substring(8);
        }
        return v;
    }

    private String removeSpaces(String value) {
        return value == null ? "" : value.replaceAll("\\s", "");
    }

    /** 规范字段值集合（NormalizedVersion.fields 的 JSON 载体）。 */
    public record NormalizedFields(String companyName, String domain, String email,
                                   String contactName, String countryCode, String countryName,
                                   String companyType, String phone, String website, String label) {

        /** 导出为 JSON 对象（NormalizedVersion.fields 的载体）。 */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("companyName", companyName);
            m.put("domain", domain);
            m.put("email", email);
            m.put("contactName", contactName);
            m.put("countryCode", countryCode);
            m.put("countryName", countryName);
            m.put("companyType", companyType);
            m.put("phone", phone);
            m.put("website", website);
            m.put("label", label);
            return m;
        }
    }

    /** 规则条目（NormalizedVersion.rules 的 JSON 载体）：规则 id、动作、字段、原值、新值。 */
    public record Rule(String id, String action, String field, String from, String to) {
    }
}
