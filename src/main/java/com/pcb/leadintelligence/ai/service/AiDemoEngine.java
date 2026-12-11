package com.pcb.leadintelligence.ai.service;

import com.pcb.leadintelligence.ai.dto.AiDtos;
import com.pcb.leadintelligence.ai.mapper.AiReadModelMapper;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本地仿真供应商（provider = {@code DEMO_FIXTURE}）。
 *
 * <p>它存在的意义不是「假装接了模型」，而是让整条链路（设置 → 额度 → 台账 → 结果校验 →
 * 人工应用）在没有外部账户时也能被真实验证（Q-27 的「配置态」）。因此：
 * <ul>
 *   <li>**不发起任何网络请求**，输入只来自本 Owner 的公司/联系人/交易记录；</li>
 *   <li>输出结构与外部供应商完全一致，走同一套 schema 与证据校验；</li>
 *   <li>{@code model} 明确标注仿真，避免被当成真实模型结论。</li>
 * </ul>
 * 规则口径与 Vue Mock（{@code src/mock/handlers/ai.ts}）一致，便于前后端对照。
 */
@Component
public class AiDemoEngine {

    public static final String MODEL = "demo-fixture (local rules, no external call)";
    public static final String PROMPT_VERSION = "demo-rules v1";

    static final Map<String, Integer> WEIGHTS = new LinkedHashMap<>();
    static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        WEIGHTS.put("industryMatch", 20);
        WEIGHTS.put("purchasingEvidence", 20);
        WEIGHTS.put("purchaseFrequency", 15);
        WEIGHTS.put("companySize", 10);
        WEIGHTS.put("contactPosition", 10);
        WEIGHTS.put("emailQuality", 10);
        WEIGHTS.put("recentPurchase", 10);
        WEIGHTS.put("sourceReliability", 5);
        LABELS.put("industryMatch", "Industry Match");
        LABELS.put("purchasingEvidence", "Purchasing Evidence");
        LABELS.put("purchaseFrequency", "Purchase Frequency");
        LABELS.put("companySize", "Company Size");
        LABELS.put("contactPosition", "Contact Position");
        LABELS.put("emailQuality", "Email Quality");
        LABELS.put("recentPurchase", "Recent Purchase Activity");
        LABELS.put("sourceReliability", "Source Reliability");
    }

    private static final List<String> SIZE_STEPS =
            List.of("1-10", "11-50", "51-200", "201-500", "501-1000", "1000+");
    private static final List<String> TITLES =
            List.of("Owner / Founder", "Procurement Manager", "Buyer", "Engineer", "Other");
    private static final List<String> EMAIL_TYPES = List.of(
            "First Outreach", "Short Follow-up", "Product / Process Introduction",
            "Case Study / Advantages", "Quotation Cover", "Reply to Customer");
    private static final List<String> TONES = List.of("Professional", "Friendly", "Concise");

    public static List<String> emailTypes() {
        return EMAIL_TYPES;
    }

    public static List<String> tones() {
        return TONES;
    }

    public static Map<String, Integer> weights() {
        return WEIGHTS;
    }

    public static Map<String, String> labels() {
        return LABELS;
    }

    /** 仿真分析结果（结构与外部供应商解析后的结果一致）。 */
    public record DemoAnalysis(AiDtos.AnalysisResult result, AiDtos.Score score, String confidence,
                               String suggestedGrade, List<String> reasoning,
                               int tradeRecords) {
    }

    /**
     * 规则评分：未知因子记 {@code null}，按 0 计分且不计入已知权重——
     * 「不知道」不会被当成「差」，也不会被当成「好」。
     */
    public DemoAnalysis analyze(Company company, List<AiReadModelMapper.ContactRow> contacts,
                                List<AiReadModelMapper.TradeRow> allTrades, String descriptionOverride,
                                String productsOverride, boolean includeTrades) {
        List<AiReadModelMapper.TradeRow> trades = includeTrades ? allTrades : List.of();
        List<AiReadModelMapper.TradeRow> pcb = trades.stream()
                .filter(t -> "PCB_HS".equals(t.getPcbRelevance()))
                .toList();
        LocalDate lastPcb = pcb.stream().map(AiReadModelMapper.TradeRow::getShipmentDate)
                .filter(java.util.Objects::nonNull).max(LocalDate::compareTo).orElse(null);
        LocalDate oneYearAgo = LocalDate.now().minusDays(365);
        long recentPcb = pcb.stream().map(AiReadModelMapper.TradeRow::getShipmentDate)
                .filter(java.util.Objects::nonNull).filter(d -> d.isAfter(oneYearAgo)).count();

        Integer bestTitleIdx = null;
        for (AiReadModelMapper.ContactRow contact : contacts) {
            int idx = TITLES.indexOf(contact.getJobTitle() == null ? "Other" : contact.getJobTitle());
            if (idx >= 0 && (bestTitleIdx == null || idx < bestTitleIdx)) {
                bestTitleIdx = idx;
            }
        }
        boolean verified = contacts.stream().anyMatch(c -> "VALID".equals(c.getEmailStatus()));
        boolean unverified = contacts.stream().anyMatch(c -> "UNVERIFIED".equals(c.getEmailStatus()));

        Map<String, Integer> scores = new LinkedHashMap<>();
        String companyType = company.getCompanyType();
        if (Boolean.TRUE.equals(company.getPcbRelated())) {
            scores.put("industryMatch", "PCB Manufacturer".equals(companyType) || "PCB Buyer".equals(companyType)
                    ? 20 : 16);
        } else if (Boolean.FALSE.equals(company.getPcbRelated())) {
            scores.put("industryMatch", 4);
        } else {
            scores.put("industryMatch", null);
        }
        scores.put("purchasingEvidence", pcb.isEmpty() ? null : Math.min(20, 8 + pcb.size() * 3));
        scores.put("purchaseFrequency", pcb.isEmpty() ? null : (int) Math.min(15, recentPcb * 4));
        int sizeIdx = company.getEmployeeSize() == null ? -1 : SIZE_STEPS.indexOf(company.getEmployeeSize());
        scores.put("companySize", sizeIdx < 0 ? null : Math.min(10, 2 + sizeIdx * 2));
        scores.put("contactPosition", bestTitleIdx == null ? null : Math.max(2, (int) Math.round(10 - bestTitleIdx * 1.2)));
        Integer emailQuality = verified ? Integer.valueOf(9) : (unverified ? Integer.valueOf(5) : null);
        scores.put("emailQuality", emailQuality);
        if (lastPcb == null) {
            scores.put("recentPurchase", null);
        } else {
            long days = ChronoUnit.DAYS.between(lastPcb, LocalDate.now());
            scores.put("recentPurchase", days < 180 ? 10 : (days < 365 ? 5 : 1));
        }
        scores.put("sourceReliability", "CUSTOMS".equals(company.getSource()) ? 5 : 4);

        List<AiDtos.Factor> breakdown = new ArrayList<>();
        int total = 0;
        int knownWeight = 0;
        for (Map.Entry<String, Integer> weight : WEIGHTS.entrySet()) {
            Integer score = scores.get(weight.getKey());
            breakdown.add(new AiDtos.Factor(weight.getKey(), LABELS.get(weight.getKey()),
                    weight.getValue(), score));
            if (score != null) {
                total += score;
                knownWeight += weight.getValue();
            }
        }
        String confidence = knownWeight >= 80 ? "High" : (knownWeight >= 55 ? "Medium" : "Low");
        String suggestedGrade = suggestedGrade(total, knownWeight);

        String description = descriptionOverride == null || descriptionOverride.isBlank()
                ? nullToEmpty(company.getDescription()) : descriptionOverride;
        String products = productsOverride == null || productsOverride.isBlank()
                ? nullToEmpty(company.getProducts()) : productsOverride;

        List<AiDtos.Evidence> tradeEvidence = new ArrayList<>();
        for (AiReadModelMapper.TradeRow trade : pcb.stream().limit(3).toList()) {
            tradeEvidence.add(new AiDtos.Evidence("TRADE", String.valueOf(trade.getId()),
                    trade.getShipmentDate() + " · HS " + trade.getHsCode() + " · "
                            + nullToEmpty(trade.getDescription()) + " · from "
                            + (trade.getExporter() == null ? "—" : trade.getExporter())));
        }
        List<AiDtos.Evidence> evidence = new ArrayList<>(tradeEvidence);
        if (company.getWebsite() != null && !company.getWebsite().isBlank()) {
            evidence.add(new AiDtos.Evidence("URL", company.getWebsite(),
                    "Company website (recorded on the company)"));
        }

        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : scores.entrySet()) {
            if (entry.getValue() == null) {
                missing.add(LABELS.get(entry.getKey()));
            }
        }
        if (company.getAnnualRevenue() == null) {
            missing.add("Annual revenue");
        }

        String businessOverview = (company.getCompanyType() == null ? "Company" : company.getCompanyType())
                + " in " + (company.getCity() == null ? nullToEmpty(company.getCountryName()) : company.getCity())
                + "; products: " + (products.isBlank() ? "unknown" : products) + "."
                + (description.isBlank() ? "" : " Description on record.");
        String pcbRelevance = Boolean.TRUE.equals(company.getPcbRelated())
                ? "Likely — company type and products reference PCB / PCBA"
                : (Boolean.FALSE.equals(company.getPcbRelated())
                ? "Unlikely from available data" : "Unknown — not enough evidence");
        String pcbaRelevance = "PCBA Manufacturer".equals(companyType) || "EMS Provider".equals(companyType)
                || "ODM".equals(companyType) ? "Likely — assembly services listed" : "Unknown";
        List<String> potential = pcb.isEmpty()
                ? List.of("Unknown — no purchasing evidence yet")
                : List.of("Multilayer rigid PCB", "Quick-turn prototypes");
        String angle = pcb.isEmpty()
                ? "Start with capability introduction; ask about current PCB sourcing."
                : "Reference recent PCB imports; offer second-source quote for multilayer boards.";

        AiDtos.AnalysisResult result = new AiDtos.AnalysisResult(businessOverview, pcbRelevance,
                pcbaRelevance, potential, tradeEvidence, angle, missing, evidence);
        AiDtos.Score score = new AiDtos.Score(total, knownWeight, breakdown);

        List<String> reasoning = new ArrayList<>();
        breakdown.stream().filter(f -> f.score() != null)
                .sorted((a, b) -> Double.compare((double) b.score() / b.weight(), (double) a.score() / a.weight()))
                .limit(3)
                .forEach(f -> reasoning.add(f.label() + ": " + f.score() + "/" + f.weight() + " — "
                        + ratioWord((double) f.score() / f.weight()) + " signal"));
        if (!missing.isEmpty()) {
            reasoning.add("Unknown (scored 0, not assumed): " + String.join(", ", missing));
        }
        reasoning.add(suggestedGrade == null
                ? "No grade suggested — only " + knownWeight + "/100 of the weight is backed by data."
                : "Suggested grade " + suggestedGrade + " — " + total + "/100 with "
                + knownWeight + "/100 of the weight known.");

        return new DemoAnalysis(result, score, confidence, suggestedGrade, reasoning, trades.size());
    }

    /** 阈值与 Vue Mock 一致；knownWeight 不足时不建议等级（TBD-16）。 */
    public static String suggestedGrade(int total, int knownWeight) {
        if (knownWeight < 50) {
            return null;
        }
        if (total >= 75) {
            return "A";
        }
        if (total >= 55) {
            return "B";
        }
        if (total >= 35) {
            return "C";
        }
        return "D";
    }

    /** 回复意图分类（规则版，移植自 Vue Mock；真实供应商走 JSON schema）。 */
    public AiDtos.ReplyAnalysis classifyReply(String text, Long emailId) {
        String lower = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        List<String> evidence = new ArrayList<>();
        String intent = "Other / unclear";
        String sentiment = "Neutral";
        boolean rfq = false;
        String unsubscribe = "No";
        boolean autoReply = false;
        if (lower.matches(".*(out of office|away from my desk|automatic reply|auto[- ]reply|on vacation|returning on).*")) {
            intent = "Out of office (auto-reply)";
            autoReply = true;
            evidence.add("Auto-reply / out-of-office keywords detected");
        } else if (lower.matches(".*(please (remove|unsubscribe)|take me off|no longer wish|unsubscribe me|opt out|remove me).*")) {
            intent = "Unsubscribe request";
            unsubscribe = lower.matches(".*(please (remove|unsubscribe)|take me off|opt out).*") ? "Explicit" : "Implied";
            evidence.add("Unsubscribe language detected");
        } else if (lower.matches(".*(quotation|quote for|how much|pricing for|price for|cost of).*")) {
            intent = "Request for quotation";
            rfq = true;
            sentiment = "Positive";
            evidence.add("Quotation / pricing keywords detected");
        } else if (lower.matches(".*(not interested|not looking|don't need|no longer need|not in the market).*")) {
            intent = "Not interested";
            sentiment = "Negative";
            evidence.add("Negative disposition language detected");
        } else if (lower.matches(".*(specification|requirement|requirements|need|looking for).*")) {
            intent = "Information request";
            sentiment = "Positive";
            evidence.add("Product / specification keywords detected");
        } else {
            evidence.add("No strong intent keywords matched");
        }
        Map<String, String> requirements = new LinkedHashMap<>();
        java.util.regex.Matcher qty = java.util.regex.Pattern
                .compile("\\b(\\d[\\d,.]*)\\s*(?:pcs|pieces|boards|units)\\b",
                        java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        if (qty.find()) {
            requirements.put("quantity", qty.group());
        }
        String summary = intent + (requirements.isEmpty() ? ""
                : " · " + String.join(", ", requirements.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue()).toList()));
        String recommended = switch (intent) {
            case "Request for quotation" ->
                    "Acknowledge and prepare a quotation based on the stated requirements.";
            case "Unsubscribe request" ->
                    "Add the address to the suppression list and never email this contact again (opt-out is always honored).";
            case "Out of office (auto-reply)" ->
                    "Do not treat this as a customer reply - keep waiting for the real contact.";
            default -> "Reply with the relevant capability information and ask one clarifying question.";
        };
        return new AiDtos.ReplyAnalysis(MODEL, summary, intent, sentiment, rfq, requirements,
                unsubscribe, autoReply, recommended, evidence,
                Instant.now().toEpochMilli(), emailId, null);
    }

    /** 邮件草稿（移植 Mock 模板；占位符保留并给出警告，绝不伪造能力与价格）。 */
    public Draft buildDraft(Company company, AiReadModelMapper.ContactRow contact,
                            List<AiReadModelMapper.TradeRow> trades, String latestAngle,
                            String product, String emailType, String tone, String background,
                            String defaultProduct) {
        String resolvedTone = TONES.contains(tone) ? tone : "Professional";
        String resolvedProduct = product == null || product.isBlank()
                ? (defaultProduct == null || defaultProduct.isBlank() ? "PCB / PCBA" : defaultProduct)
                : product;
        String name = company.getCompanyName();
        List<AiReadModelMapper.TradeRow> pcb = trades.stream()
                .filter(t -> "PCB_HS".equals(t.getPcbRelevance()))
                .sorted((a, b) -> {
                    LocalDate da = a.getShipmentDate() == null ? LocalDate.MIN : a.getShipmentDate();
                    LocalDate db = b.getShipmentDate() == null ? LocalDate.MIN : b.getShipmentDate();
                    return db.compareTo(da);
                }).toList();

        List<AiDtos.DraftEvidence> evidence = new ArrayList<>();
        if (company.getProducts() != null && !company.getProducts().isBlank()) {
            evidence.add(new AiDtos.DraftEvidence("Products on record: " + company.getProducts(),
                    "Company", "/crm/companies/" + company.getId() + "?tab=overview"));
        }
        if (company.getWebsite() != null && !company.getWebsite().isBlank()) {
            evidence.add(new AiDtos.DraftEvidence("Website: " + company.getWebsite(),
                    "Company", "/crm/companies/" + company.getId() + "?tab=overview"));
        }
        if (!pcb.isEmpty()) {
            AiReadModelMapper.TradeRow latest = pcb.get(0);
            evidence.add(new AiDtos.DraftEvidence(
                    "Latest PCB shipment: " + latest.getShipmentDate() + " · HS " + latest.getHsCode(),
                    "Trade records", "/crm/trade-records?id=" + latest.getId()));
        }
        if (contact != null && contact.getJobTitle() != null) {
            evidence.add(new AiDtos.DraftEvidence(
                    "Recipient: " + contact.getFullName() + " · " + contact.getJobTitle(),
                    "Contact", "/crm/companies/" + company.getId() + "?tab=contacts"));
        }
        if (background != null && !background.isBlank()) {
            evidence.add(new AiDtos.DraftEvidence("Customer background you entered", "You", ""));
        }
        if (latestAngle != null && !latestAngle.isBlank()) {
            evidence.add(new AiDtos.DraftEvidence("Suggested angle: " + latestAngle,
                    "Analysis", "/ai/company-analysis?company=" + company.getId()));
        }

        String first = contact == null ? null : contact.getFullName().split("\\s+")[0];
        String greet = contact == null ? "Dear Sir or Madam,"
                : ("Friendly".equals(resolvedTone) ? "Hi " + first + "," : "Dear " + contact.getFullName() + ",");
        String hook = !pcb.isEmpty()
                ? "I noticed that " + name + " sources printed circuit boards internationally"
                : (company.getProducts() != null && !company.getProducts().isBlank()
                ? "I saw that " + name + " works on " + company.getProducts().split("[;,]")[0].trim()
                : "I came across " + name + " on " + (company.getWebsite() == null ? "the web" : company.getWebsite()));
        String cap = "[Insert your verified capabilities — layer count, materials, finishes, certifications, lead times]";
        Map<String, String[]> templates = new LinkedHashMap<>();
        templates.put("First Outreach", new String[]{
                "PCB manufacturing partner for " + name,
                hook + ". We produce " + resolvedProduct + " for international electronics brands.\n\n" + cap
                        + "\n\nWould it be useful to compare our offer with your current supplier? "
                        + "I can send a quotation for one of your running products."});
        templates.put("Short Follow-up", new String[]{
                "Following up — " + name,
                hook + " earlier. Have you had a chance to review our " + resolvedProduct + " offer?\n\n"
                        + cap + "\n\nHappy to answer any open questions."});
        templates.put("Product / Process Introduction", new String[]{
                resolvedProduct + " process overview — " + name,
                hook + ". A short overview of our process:\n\n"
                        + "[Insert your verified process steps — imaging, plating, test, inspection]\n\n"
                        + cap + "\n\nIf any of this matches your requirements, I can share the full process document."});
        templates.put("Case Study / Advantages", new String[]{
                "How similar buyers source " + resolvedProduct + " — case for " + name,
                hook + ". A recent case:\n\n[Insert one verified customer case — region, layer count, result]\n\n"
                        + cap + "\n\nI can send the full case study if it looks relevant."});
        templates.put("Quotation Cover", new String[]{
                "Quotation — " + resolvedProduct + " for " + name,
                hook + ". Attached is our quotation for " + resolvedProduct
                        + ".\n\n[Prices — insert the approved quotation lines]\n\n" + cap
                        + "\n\nThe quotation is valid for 30 days — happy to walk through the details."});
        templates.put("Reply to Customer", new String[]{
                "Re: your inquiry — " + name,
                "Thank you for your reply.\n\n[Answer the customer's question directly — no assumptions]\n\n"
                        + cap + "\n\nIf anything else is open, I am happy to help."});
        String[] template = templates.get(emailType);
        String subject = template[0];
        String body = greet + "\n\n" + template[1] + "\n\n"
                + ("Friendly".equals(resolvedTone) ? "Thanks," : "Best regards,") + "\n{{sender_name}}";

        List<String> warnings = new ArrayList<>();
        if (body.matches("(?s).*\\[(Insert|Prices|Answer).*")) {
            warnings.add("The draft contains [placeholders] — replace them before approving.");
        }
        if (contact == null) {
            warnings.add("No contact selected — greeting is generic.");
        } else if (contact.getEmailStatus() != null && !"VALID".equals(contact.getEmailStatus())) {
            warnings.add("Contact email is " + contact.getEmailStatus() + " — pre-send checks may block sending.");
        }
        if (company.getLeadStatus() != null
                && List.of("DO_NOT_CONTACT", "WON", "LOST").contains(company.getLeadStatus())) {
            warnings.add("Company is " + company.getLeadStatus() + " — marketing email is blocked or stopped.");
        }
        String chinese = "【中文说明】这是一封" + zhType(emailType) + "（" + resolvedTone + " 语气），收件人："
                + (contact == null ? "未选择联系人（通用称呼）" : contact.getFullName()
                + (contact.getJobTitle() == null ? "" : "（" + contact.getJobTitle() + "）"))
                + "。" + (latestAngle == null || latestAngle.isBlank() ? "" : "个性化切入来自最近的 AI 分析建议。")
                + (evidence.isEmpty() ? "个性化依据不足，仅使用了公司名称。"
                : "个性化依据：" + String.join("、", evidence.stream().map(AiDtos.DraftEvidence::source).distinct().toList()) + "。")
                + (warnings.isEmpty() ? "草稿无占位符或风险提示。" : "注意：" + String.join(" ", warnings));
        return new Draft(subject, body, chinese, evidence, warnings);
    }

    public record Draft(String subject, String body, String chineseExplanation,
                        List<AiDtos.DraftEvidence> evidence, List<String> warnings) {
    }

    private static String zhType(String emailType) {
        return switch (emailType) {
            case "First Outreach" -> "首次开发信";
            case "Short Follow-up" -> "简短跟进";
            case "Product / Process Introduction" -> "产品/工艺介绍";
            case "Case Study / Advantages" -> "案例/优势介绍";
            case "Quotation Cover" -> "报价附信";
            case "Reply to Customer" -> "客户回复";
            default -> emailType;
        };
    }

    private static String ratioWord(double ratio) {
        return ratio >= 0.75 ? "strong" : (ratio >= 0.4 ? "partial" : "weak");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
