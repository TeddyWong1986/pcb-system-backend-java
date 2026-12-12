package com.pcb.leadintelligence.analytics.service;

import com.pcb.leadintelligence.analytics.dto.AnalyticsDtos.MetricEntry;

import java.util.List;

/**
 * 统一指标字典（J23，API-14.04）：Dashboard / Analytics 共用的指标口径与版本。
 *
 * <p>版本随口径变化而递增；三个报表响应都带 {@code metricsVersion}，出差异时可回查
 * 「当时用的是哪一版定义」。条目固定列出分子、分母、时间边界、归档处理与下钻目标，
 * 避免同一指标在页面、SQL 与验收报告里出现三套说法。
 */
public final class MetricDictionary {

    /** 口径版本。改动分子/分母/时间边界/归因规则时递增。 */
    public static final String VERSION = "analytics-2026.12.1";

    private static final List<MetricEntry> ENTRIES = List.of(
            entry("leads", "source",
                    "companies with archived_at IS NULL",
                    "—",
                    "created_at in [from, to), owner-timezone midnight anchor",
                    "archived companies excluded",
                    "/crm/companies?source={source}",
                    "Primary-source attribution: one company counts for one source (TBD-17)."),
            entry("qualified", "source",
                    "leads whose lead_status is one of QUALIFIED/INTERESTED/QUOTATION/SAMPLE/NEGOTIATION/WON",
                    "leads",
                    "same cohort window as leads",
                    "archived companies excluded",
                    "/crm/companies?source={source}&status=QUALIFIED",
                    "Status based only; opportunity stage is not folded in here."),
            entry("contacted", "source",
                    "leads with at least one email_send_jobs row in status ACCEPTED",
                    "leads",
                    "send job may be outside the window (all history counts)",
                    "send jobs have no archive flag",
                    "/email/sent?companyId={companyId}",
                    "SMTP ACCEPTED is not delivery; repeated sends do not increase the count (per-company EXISTS)."),
            entry("replied", "source",
                    "leads with at least one inbound email_inbox_messages row",
                    "leads",
                    "inbound message may be outside the window (all history counts)",
                    "inbox messages have no archive flag",
                    "/email/inbox?companyId={companyId}",
                    "Auto-replies are not distinguishable before J14; duplicates are impossible "
                            + "(owner_id, message_id unique)."),
            entry("opportunities", "source",
                    "count of opportunities attached to the cohort companies",
                    "—",
                    "opportunity created_at is not windowed",
                    "archived companies excluded via cohort",
                    "/sales/opportunities?companyId={companyId}",
                    "One company may own several opportunities; rows are opportunity counts, not company counts."),
            entry("won", "source",
                    "leads whose lead_status = WON or that own an opportunity in stage WON",
                    "leads",
                    "current snapshot",
                    "archived companies excluded",
                    "/sales/opportunities?stage=WON",
                    "Company-level dedupe: several WON opportunities still count the company once."),
            entry("conversionRate", "source",
                    "won",
                    "leads",
                    "same cohort window as leads",
                    "archived companies excluded",
                    "/crm/companies?source={source}",
                    "Null (page shows —) when leads = 0; never 0%."),
            entry("sent", "email",
                    "email_send_jobs in status ACCEPTED/FAILED/UNKNOWN",
                    "—",
                    "created_at in [from, to)",
                    "send jobs have no archive flag; queued/blocked/paused/cancelled never counted",
                    "/email/sent",
                    "Attempted sends only (EMAIL-FLOW §5 three-way split, frozen in J17)."),
            entry("accepted", "email",
                    "email_send_jobs in status ACCEPTED",
                    "sent",
                    "created_at in [from, to)",
                    "—",
                    "/email/sent?status=ACCEPTED",
                    "SMTP acceptance is not delivery."),
            entry("failed", "email",
                    "email_send_jobs in status FAILED",
                    "sent",
                    "created_at in [from, to)",
                    "—",
                    "/email/sent?status=FAILED",
                    "Unknown results (UNKNOWN) are reported separately and never counted as success."),
            entry("bounced", "email",
                    "email_suppressions with reason BOUNCED added in the period",
                    "sent",
                    "created_at in [from, to)",
                    "soft-deleted suppressions (removed_at not null) excluded",
                    "/email/suppressions?reason=BOUNCED",
                    "Counts suppression records, not outbound messages: a bounce is only known once "
                            + "a suppression is written (IMAP DSN parsing lands in J14)."),
            entry("unsubscribes", "email",
                    "email_suppressions with reason UNSUBSCRIBED added in the period",
                    "—",
                    "created_at in [from, to)",
                    "soft-deleted suppressions excluded",
                    "/email/suppressions?reason=UNSUBSCRIBED",
                    "Unsubscribe is a stop signal; it also blocks future sends in precheck."),
            entry("replies", "email",
                    "inbound email_inbox_messages received in the period",
                    "accepted",
                    "received_at in [from, to)",
                    "—",
                    "/email/inbox",
                    "With an account filter this becomes the replies attributed to that account "
                            + "(see replyAttribution)."),
            entry("replyRate", "email",
                    "replies",
                    "accepted",
                    "both sides use the same window",
                    "—",
                    "/email/inbox",
                    "Null when accepted = 0; never 0%."),
            entry("replyAttribution", "email",
                    "inbound message attributed to the account of the latest ACCEPTED send job to the same company",
                    "replies",
                    "latest accepted job must be at or before the reply timestamp",
                    "—",
                    "/email/sent?accountId={accountId}",
                    "Inbound rows have no account column before J14; attribution is deterministic and "
                            + "partitions replies (per-account rows never exceed the total)."),
            entry("trendBucket", "email",
                    "sent / accepted / replies per bucket",
                    "—",
                    "continuous buckets from the window start; step day (≤35d), week (≤120d), month (else), max 400 buckets",
                    "—",
                    "—",
                    "Buckets start at the window start (not at calendar boundaries) and are anchored "
                            + "to the owner timezone; empty buckets stay 0."),
            entry("stage", "conversion",
                    "cohort companies whose highest reached stage >= stage index",
                    "leads",
                    "same cohort window as leads",
                    "archived companies excluded",
                    "/crm/pipeline (stages 1-4) · /sales/opportunities (stages 5-8)",
                    "Reached = max(lead status, opportunity stage, contacted 1, replied 2); "
                            + "LOST/NURTURE/DO_NOT_CONTACT stay in Leads and are also listed in off."),
            entry("offFunnel", "conversion",
                    "cohort companies with lead_status LOST/NURTURE/DO_NOT_CONTACT",
                    "—",
                    "same cohort window as leads",
                    "archived companies excluded",
                    "/crm/pipeline",
                    "Off-path statuses are reported next to the funnel instead of inventing a stage."),
            entry("byGrade", "conversion",
                    "cohort companies per lead_grade (null = Unknown)",
                    "—",
                    "same cohort window as leads",
                    "archived companies excluded",
                    "/crm/companies?grade={grade}",
                    "won uses the same reached-stage rule as the funnel Won stage."),
            entry("capability", "source",
                    "lead_sources configuration and connection evidence for the source type",
                    "—",
                    "current snapshot",
                    "—",
                    "/lead-generation/data-sources",
                    "Null = no configuration for that source (page shows user import); the label is "
                            + "derived by SourceService, never stored."));

    private MetricDictionary() {
    }

    public static List<MetricEntry> entries() {
        return ENTRIES;
    }

    private static MetricEntry entry(String key, String group, String numerator, String denominator,
                                     String timeBoundary, String archived, String drilldown, String note) {
        return new MetricEntry(key, group, numerator, denominator, timeBoundary, archived, drilldown, note);
    }
}
