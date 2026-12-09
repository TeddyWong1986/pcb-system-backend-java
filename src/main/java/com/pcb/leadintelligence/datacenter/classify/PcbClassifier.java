package com.pcb.leadintelligence.datacenter.classify;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * PCB 厂分类器（API-CONTRACT §3.2 PcbClassifier）。
 *
 * <p>判定规则（任一命中即命中）：
 * <ul>
 *   <li>companyType ∈ {PCB_MANUFACTURER, PCB, PCB制造, PCB工厂, 电路板厂}；</li>
 *   <li>companyName 含 电路/板厂/PCB；</li>
 *   <li>domain 或 website 含 pcb。</li>
 * </ul>
 *
 * <p>分类结果带 evidence（命中规则 + 值），供人工复核页展示判定依据，
 * 也供去重证据链引用（判定可解释、可追溯）。
 */
@Component
public class PcbClassifier {

    private static final List<String> PCB_TYPES = List.of(
            "PCB_MANUFACTURER", "PCB", "PCB制造", "PCB工厂", "电路板厂");

    /** 判定：是否 PCB 厂。 */
    public boolean isPcbManufacturer(String companyType, String companyName,
                                    String domain, String website) {
        return evidence(companyType, companyName, domain, website) != null;
    }

    /**
     * 判定 + 证据：返回命中规则描述，未命中返回 null。
     * 证据格式：{rule, value}，rule ∈ {companyType, companyName, domain, website}。
     */
    public ClassificationEvidence classify(String companyType, String companyName,
                                           String domain, String website) {
        String type = normalizeType(companyType);
        if (PCB_TYPES.contains(type)) {
            return new ClassificationEvidence(true, "companyType", companyType);
        }
        String name = companyName == null ? "" : companyName.toLowerCase(Locale.ROOT);
        if (name.contains("电路") || name.contains("板厂") || name.contains("pcb")) {
            return new ClassificationEvidence(true, "companyName", companyName);
        }
        String dom = domain == null ? "" : domain.toLowerCase(Locale.ROOT);
        if (dom.contains("pcb")) {
            return new ClassificationEvidence(true, "domain", domain);
        }
        String site = website == null ? "" : website.toLowerCase(Locale.ROOT);
        if (site.contains("pcb")) {
            return new ClassificationEvidence(true, "website", website);
        }
        return new ClassificationEvidence(false, null, null);
    }

    /** 便捷入口：判定并返回证据（null 表示非 PCB 厂）。 */
    public ClassificationEvidence evidence(String companyType, String companyName,
                                          String domain, String website) {
        return classify(companyType, companyName, domain, website);
    }

    private String normalizeType(String companyType) {
        if (companyType == null) {
            return "";
        }
        return companyType.trim().toUpperCase(Locale.ROOT);
    }

    /** 判定证据：命中规则与触发值。 */
    public record ClassificationEvidence(boolean isPcbManufacturer, String rule, String value) {
    }
}
