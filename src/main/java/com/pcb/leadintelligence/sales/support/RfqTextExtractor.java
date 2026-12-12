package com.pcb.leadintelligence.sales.support;

import com.pcb.leadintelligence.sales.dto.SalesPayloads;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 入站邮件的规则化 RFQ 抽取（API-16.02，PRD「Inbox → RFQ」）。
 *
 * <p>只做关键词与正则，不调用 AI：预填值是「可能的答案」，用户必须在表单里确认，
 * 因此这里宁可留空也不猜。识别不到就返回 null，前端显示空输入框。
 *
 * <p>判断是否像询价看两类信号：主题/正文出现 RFQ、quotation、price 等词，
 * 或出现「数量 + 板参数」组合。布尔值只用于提示，不阻止建单（人工判断优先）。
 */
public final class RfqTextExtractor {

    private static final Pattern RFQ_WORDS = Pattern.compile(
            "(?i)\\b(rfq|quotation|quote|pricing|price list|unit price)\\b|询价|报价|打样");

    private static final Pattern QUANTITY = Pattern.compile(
            "(?i)(?:qty|quantity|数量)\\s*[:：=]?\\s*([\\d,]{1,9})"
                    + "|([\\d,]{1,9})\\s*(?:pcs|pieces|units|boards|片|块)");

    private static final Pattern LAYERS = Pattern.compile(
            "(?i)\\b(\\d{1,2})\\s*(?:-?layers?|l)\\b|(\\d{1,2})\\s*层");

    private static final Pattern THICKNESS = Pattern.compile(
            "(?i)(?:thickness|thick|board thickness)\\s*[:：=]?\\s*(\\d+(?:\\.\\d+)?)\\s*mm"
                    + "|(\\d+(?:\\.\\d+)?)\\s*mm\\s*(?:thick|thickness)");

    private static final Pattern COPPER = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*oz");

    private static final Pattern FINISH = Pattern.compile(
            "(?i)\\b(hasl(?:\\s+lead[- ]free)?|enig|enepig|osp|immersion silver|hard gold|沉金|喷锡)\\b");

    private static final Pattern MATERIAL = Pattern.compile(
            "(?i)\\b(fr-?4|cem-?1|cem-?3|rogers|aluminum|aluminium|polyimide|ptfe)\\b");

    private static final Pattern SIZE = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*(?:x|×|\\*)\\s*(\\d+(?:\\.\\d+)?)\\s*mm");

    private static final Pattern MIN_TRACE = Pattern.compile(
            "(?i)(?:min(?:imum)?\\s*(?:trace|track|line)\\s*(?:width)?\\s*[:：=]?\\s*)?"
                    + "(\\d+(?:\\.\\d+)?)\\s*/\\s*(\\d+(?:\\.\\d+)?)\\s*mm");

    private static final Pattern DELIVERY_DATE = Pattern.compile(
            "(?i)(?:delivery|deliver|ship(?:ping)?|due|needed|by|交期|交货)\\D{0,24}(\\d{4}-\\d{2}-\\d{2})");

    private RfqTextExtractor() {
    }

    public record Extracted(String product, Integer quantity, SalesPayloads.PcbSpecPayload spec,
                            String deliveryText, boolean rfqDetected) {
    }

    public static Extracted analyze(String subject, String body) {
        String text = ((subject == null ? "" : subject) + "\n" + (body == null ? "" : body)).trim();
        if (text.isEmpty()) {
            return new Extracted("PCB", null,
                    new SalesPayloads.PcbSpecPayload(null, null, null, null, null, null, null),
                    null, false);
        }
        Integer layers = firstInt(LAYERS, text);
        Integer quantity = quantity(text);
        String material = firstGroup(MATERIAL, text);
        String product = text.toLowerCase(Locale.ROOT).matches("(?s).*\\b(pcba|assembly)\\b.*")
                ? "PCBA" : "PCB";
        SalesPayloads.PcbSpecPayload spec = new SalesPayloads.PcbSpecPayload(
                layers == null || layers < 1 || layers > 64 ? null : layers,
                material == null ? null : material.toUpperCase(Locale.ROOT),
                firstGroup(THICKNESS, text),
                firstGroup(COPPER, text),
                firstGroup(FINISH, text),
                size(text),
                minTrace(text));
        boolean detected = RFQ_WORDS.matcher(text).find() || (quantity != null && layers != null);
        return new Extracted(product, quantity, spec, firstGroup(DELIVERY_DATE, text), detected);
    }

    private static Integer quantity(String text) {
        Matcher matcher = QUANTITY.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            Integer value = parse(raw);
            if (value != null && value > 0) {
                return value;
            }
        }
        return null;
    }

    private static Integer firstInt(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return parse(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
    }

    private static Integer parse(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw.replace(",", "").trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String firstGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        for (int index = 1; index <= matcher.groupCount(); index++) {
            if (matcher.group(index) != null && !matcher.group(index).isBlank()) {
                return matcher.group(index).trim();
            }
        }
        return null;
    }

    private static String size(String text) {
        Matcher matcher = SIZE.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1) + "x" + matcher.group(2) + "mm";
    }

    private static String minTrace(String text) {
        Matcher matcher = MIN_TRACE.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1) + "/" + matcher.group(2) + "mm";
    }
}
