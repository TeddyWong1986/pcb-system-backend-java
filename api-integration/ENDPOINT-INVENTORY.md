# Vue API 路由盘点

基线日期 2026-12-06。扫描 `front-vue/src/api/modules/*.ts` 的 `client.get/post/put/patch/delete` 调用点。路径省略 `/api/v1`，比较时忽略路径参数变量名。本文按调用点追踪 Vue 的实际依赖，后端实现及发布范围以 [实施任务](TASKS.md) 和冻结后的 OpenAPI 为准。

共 **163 个调用点 / 157 个不同 Method + 路径**。其中 **62 个** 与[旧 API 原稿第 3～9 节](../../docs/API-SPEC.md)的表格路由匹配，**95 个** 未列于这七节，其中包含旧稿第 11 节候选路由和 Vue 新增调用。匹配结果只按方法和路径比较，字段和语义需单独核对。

| Method | 路径 | Vue 调用点 | 任务 | 原稿 §3～9 |
|---|---|---|---|---|
| GET | `/ai/meta` | [ai.ts:82](../../front-vue/src/api/modules/ai.ts#L82) | API-15 | 未列 |
| POST | `/ai/companies/{companyId}/analyze` | [ai.ts:84](../../front-vue/src/api/modules/ai.ts#L84) | API-15 | 匹配 |
| POST | `/ai/companies/{companyId}/score` | [ai.ts:86](../../front-vue/src/api/modules/ai.ts#L86) | API-15 | 匹配 |
| GET | `/ai/companies/{companyId}/history` | [ai.ts:89](../../front-vue/src/api/modules/ai.ts#L89)<br>[companies.ts:74](../../front-vue/src/api/modules/companies.ts#L74) | API-15 | 未列 |
| GET | `/ai/analysis/{id}` | [ai.ts:91](../../front-vue/src/api/modules/ai.ts#L91) | API-15 | 匹配 |
| POST | `/ai/companies/{companyId}/apply-grade` | [ai.ts:94](../../front-vue/src/api/modules/ai.ts#L94) | API-15 | 未列 |
| GET | `/ai/scoring-config` | [ai.ts:96](../../front-vue/src/api/modules/ai.ts#L96) | API-15 | 未列 |
| GET | `/ai/runs` | [ai.ts:98](../../front-vue/src/api/modules/ai.ts#L98) | API-15 | 未列 |
| POST | `/ai/emails/generate` | [ai.ts:100](../../front-vue/src/api/modules/ai.ts#L100) | API-15 | 匹配 |
| GET | `/ai/emails/drafts` | [ai.ts:102](../../front-vue/src/api/modules/ai.ts#L102) | API-15 | 未列 |
| POST | `/ai/emails/analyze` | [ai.ts:104](../../front-vue/src/api/modules/ai.ts#L104)<br>[email.ts:243](../../front-vue/src/api/modules/email.ts#L243) | API-15 | 匹配 |
| POST | `/auth/login` | [auth.ts:27](../../front-vue/src/api/modules/auth.ts#L27) | API-03 | 未列 |
| POST | `/auth/logout` | [auth.ts:29](../../front-vue/src/api/modules/auth.ts#L29) | API-03 | 未列 |
| GET | `/raw-data` | [datacenter.ts:70](../../front-vue/src/api/modules/datacenter.ts#L70) | API-08 | 匹配 |
| GET | `/raw-data/{rawId}` | [datacenter.ts:71](../../front-vue/src/api/modules/datacenter.ts#L71)<br>[leadgen.ts:64](../../front-vue/src/api/modules/leadgen.ts#L64) | API-08 | 匹配 |
| GET | `/normalized-data` | [datacenter.ts:72](../../front-vue/src/api/modules/datacenter.ts#L72) | API-08 | 未列 |
| GET | `/normalized-data/{rawId}` | [datacenter.ts:73](../../front-vue/src/api/modules/datacenter.ts#L73) | API-08 | 未列 |
| POST | `/data/normalize` | [datacenter.ts:74](../../front-vue/src/api/modules/datacenter.ts#L74) | API-08 | 匹配 |
| PUT | `/normalized-data/{rawId}` | [datacenter.ts:75](../../front-vue/src/api/modules/datacenter.ts#L75) | API-08 | 未列 |
| POST | `/normalized-data/{rawId}/review` | [datacenter.ts:77](../../front-vue/src/api/modules/datacenter.ts#L77) | API-08 | 未列 |
| GET | `/duplicate-reviews` | [datacenter.ts:78](../../front-vue/src/api/modules/datacenter.ts#L78) | API-08 | 未列 |
| GET | `/duplicate-reviews/{caseId}` | [datacenter.ts:79](../../front-vue/src/api/modules/datacenter.ts#L79) | API-08 | 未列 |
| POST | `/duplicate-reviews/{caseId}/resolve` | [datacenter.ts:81](../../front-vue/src/api/modules/datacenter.ts#L81) | API-08 | 未列 |
| POST | `/companies/deduplicate` | [datacenter.ts:82](../../front-vue/src/api/modules/datacenter.ts#L82) | API-08 | 匹配 |
| GET | `/imports` | [datacenter.ts:83](../../front-vue/src/api/modules/datacenter.ts#L83) | API-08 | 未列 |
| GET | `/imports/{batchId}` | [datacenter.ts:84](../../front-vue/src/api/modules/datacenter.ts#L84) | API-08 | 未列 |
| POST | `/imports` | [datacenter.ts:85](../../front-vue/src/api/modules/datacenter.ts#L85)<br>[leadgen.ts:65](../../front-vue/src/api/modules/leadgen.ts#L65) | API-08 | 未列 |
| POST | `/companies/import-preview` | [datacenter.ts:86](../../front-vue/src/api/modules/datacenter.ts#L86) | API-08 | 未列 |
| POST | `/companies/batch-import` | [datacenter.ts:88](../../front-vue/src/api/modules/datacenter.ts#L88) | API-08 | 匹配 |
| POST | `/raw-data/{rawId}/import` | [datacenter.ts:90](../../front-vue/src/api/modules/datacenter.ts#L90)<br>[leadgen.ts:66](../../front-vue/src/api/modules/leadgen.ts#L66) | API-08 | 匹配 |
| GET | `/contacts` | [contacts.ts:35](../../front-vue/src/api/modules/contacts.ts#L35) | API-06 | 匹配 |
| GET | `/contacts/{contactId}` | [contacts.ts:36](../../front-vue/src/api/modules/contacts.ts#L36) | API-06 | 未列 |
| POST | `/contacts` | [contacts.ts:37](../../front-vue/src/api/modules/contacts.ts#L37) | API-06 | 匹配 |
| PUT | `/contacts/{contactId}` | [contacts.ts:38](../../front-vue/src/api/modules/contacts.ts#L38) | API-06 | 匹配 |
| DELETE | `/contacts/{contactId}` | [contacts.ts:39](../../front-vue/src/api/modules/contacts.ts#L39) | API-06 | 匹配 |
| POST | `/contacts/{contactId}/restore` | [contacts.ts:40](../../front-vue/src/api/modules/contacts.ts#L40) | API-06 | 未列 |
| POST | `/contacts/import-preview` | [contacts.ts:41](../../front-vue/src/api/modules/contacts.ts#L41) | API-06 | 未列 |
| POST | `/contacts/batch-import` | [contacts.ts:43](../../front-vue/src/api/modules/contacts.ts#L43) | API-06 | 未列 |
| GET | `/analytics/source-performance` | [analytics.ts:27](../../front-vue/src/api/modules/analytics.ts#L27) | API-14 | 未列 |
| GET | `/analytics/email-performance` | [analytics.ts:30](../../front-vue/src/api/modules/analytics.ts#L30) | API-14 | 未列 |
| GET | `/analytics/conversion` | [analytics.ts:33](../../front-vue/src/api/modules/analytics.ts#L33) | API-14 | 未列 |
| GET | `/companies` | [companies.ts:55](../../front-vue/src/api/modules/companies.ts#L55) | API-05 | 匹配 |
| GET | `/companies/{companyId}` | [companies.ts:56](../../front-vue/src/api/modules/companies.ts#L56) | API-05 | 匹配 |
| POST | `/companies` | [companies.ts:57](../../front-vue/src/api/modules/companies.ts#L57) | API-05 | 匹配 |
| PUT | `/companies/{companyId}` | [companies.ts:58](../../front-vue/src/api/modules/companies.ts#L58) | API-05 | 匹配 |
| DELETE | `/companies/{companyId}` | [companies.ts:59](../../front-vue/src/api/modules/companies.ts#L59) | API-05 | 匹配 |
| POST | `/companies/{companyId}/restore` | [companies.ts:60](../../front-vue/src/api/modules/companies.ts#L60) | API-05 | 未列 |
| GET | `/companies/{companyId}/contacts` | [companies.ts:62](../../front-vue/src/api/modules/companies.ts#L62) | API-05 | 匹配 |
| GET | `/companies/{companyId}/trade-records` | [companies.ts:64](../../front-vue/src/api/modules/companies.ts#L64) | API-05 | 匹配 |
| GET | `/companies/{companyId}/emails` | [companies.ts:66](../../front-vue/src/api/modules/companies.ts#L66) | API-05 | 匹配 |
| GET | `/companies/{companyId}/sources` | [companies.ts:68](../../front-vue/src/api/modules/companies.ts#L68) | API-05 | 匹配 |
| GET | `/companies/{companyId}/timeline` | [companies.ts:70](../../front-vue/src/api/modules/companies.ts#L70) | API-05 | 匹配 |
| GET | `/followups` | [companies.ts:72](../../front-vue/src/api/modules/companies.ts#L72)<br>[followup.ts:67](../../front-vue/src/api/modules/followup.ts#L67) | API-13 | 匹配 |
| GET | `/dashboard/overview` | [dashboard.ts:50](../../front-vue/src/api/modules/dashboard.ts#L50) | API-14 | 匹配 |
| GET | `/dashboard/leads-trend` | [dashboard.ts:51](../../front-vue/src/api/modules/dashboard.ts#L51) | API-14 | 匹配 |
| GET | `/dashboard/source-stats` | [dashboard.ts:52](../../front-vue/src/api/modules/dashboard.ts#L52) | API-14 | 匹配 |
| GET | `/dashboard/conversion` | [dashboard.ts:53](../../front-vue/src/api/modules/dashboard.ts#L53) | API-14 | 匹配 |
| GET | `/dashboard/followup-stats` | [dashboard.ts:54](../../front-vue/src/api/modules/dashboard.ts#L54) | API-14 | 匹配 |
| GET | `/dashboard/country-stats` | [dashboard.ts:56](../../front-vue/src/api/modules/dashboard.ts#L56) | API-14 | 未列 |
| GET | `/dashboard/grade-stats` | [dashboard.ts:58](../../front-vue/src/api/modules/dashboard.ts#L58) | API-14 | 未列 |
| GET | `/dashboard/pending-replies` | [dashboard.ts:60](../../front-vue/src/api/modules/dashboard.ts#L60) | API-14 | 未列 |
| GET | `/activities` | [dashboard.ts:61](../../front-vue/src/api/modules/dashboard.ts#L61) | API-14 | 未列 |
| GET | `/notifications` | [dashboard.ts:63](../../front-vue/src/api/modules/dashboard.ts#L63) | API-14 | 未列 |
| GET | `/sources` | [leadgen.ts:49](../../front-vue/src/api/modules/leadgen.ts#L49) | API-07 / API-08 | 匹配 |
| PUT | `/sources/{sourceId}/config` | [leadgen.ts:51](../../front-vue/src/api/modules/leadgen.ts#L51) | API-07 / API-08 | 未列 |
| POST | `/sources/{sourceId}/test` | [leadgen.ts:52](../../front-vue/src/api/modules/leadgen.ts#L52) | API-07 / API-08 | 未列 |
| PUT | `/sources/{sourceId}/enabled` | [leadgen.ts:53](../../front-vue/src/api/modules/leadgen.ts#L53) | API-07 / API-08 | 未列 |
| POST | `/search` | [leadgen.ts:54](../../front-vue/src/api/modules/leadgen.ts#L54) | API-07 / API-08 | 匹配 |
| GET | `/search-history` | [leadgen.ts:55](../../front-vue/src/api/modules/leadgen.ts#L55) | API-07 / API-08 | 未列 |
| GET | `/searches/{id}` | [leadgen.ts:56](../../front-vue/src/api/modules/leadgen.ts#L56) | API-07 / API-08 | 未列 |
| GET | `/searches/{id}/results` | [leadgen.ts:58](../../front-vue/src/api/modules/leadgen.ts#L58) | API-07 / API-08 | 未列 |
| GET | `/crawl-tasks` | [leadgen.ts:59](../../front-vue/src/api/modules/leadgen.ts#L59) | API-07 / API-08 | 匹配 |
| GET | `/crawl-tasks/{id}` | [leadgen.ts:60](../../front-vue/src/api/modules/leadgen.ts#L60) | API-07 / API-08 | 匹配 |
| POST | `/crawl-tasks/{id}/retry` | [leadgen.ts:61](../../front-vue/src/api/modules/leadgen.ts#L61) | API-07 / API-08 | 匹配 |
| POST | `/crawl-tasks/{id}/cancel` | [leadgen.ts:62](../../front-vue/src/api/modules/leadgen.ts#L62) | API-07 / API-08 | 匹配 |
| GET | `/crawl-tasks/{id}/logs` | [leadgen.ts:63](../../front-vue/src/api/modules/leadgen.ts#L63) | API-07 / API-08 | 匹配 |
| GET | `/customs/records` | [trade.ts:30](../../front-vue/src/api/modules/trade.ts#L30) | API-09 | 匹配 |
| GET | `/customs/records/{recordId}` | [trade.ts:31](../../front-vue/src/api/modules/trade.ts#L31) | API-09 | 匹配 |
| POST | `/customs/records/{recordId}/link` | [trade.ts:32](../../front-vue/src/api/modules/trade.ts#L32) | API-09 | 未列 |
| POST | `/customs/import-preview` | [trade.ts:33](../../front-vue/src/api/modules/trade.ts#L33) | API-09 | 未列 |
| POST | `/customs/import` | [trade.ts:35](../../front-vue/src/api/modules/trade.ts#L35) | API-09 | 匹配 |
| GET | `/email-accounts` | [email.ts:202](../../front-vue/src/api/modules/email.ts#L202) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/email-accounts` | [email.ts:203](../../front-vue/src/api/modules/email.ts#L203) | API-10 / API-11 / API-12 | 匹配 |
| PUT | `/email-accounts/{id}` | [email.ts:204](../../front-vue/src/api/modules/email.ts#L204) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/email-accounts/{id}/test` | [email.ts:206](../../front-vue/src/api/modules/email.ts#L206) | API-10 / API-11 / API-12 | 匹配 |
| PUT | `/email-accounts/{id}/enabled` | [email.ts:208](../../front-vue/src/api/modules/email.ts#L208) | API-10 / API-11 / API-12 | 未列 |
| DELETE | `/email-accounts/{id}` | [email.ts:209](../../front-vue/src/api/modules/email.ts#L209) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/emails/preview` | [email.ts:210](../../front-vue/src/api/modules/email.ts#L210) | API-10 / API-11 / API-12 | 未列 |
| POST | `/emails/precheck` | [email.ts:211](../../front-vue/src/api/modules/email.ts#L211) | API-10 / API-11 / API-12 | 未列 |
| POST | `/emails/send` | [email.ts:212](../../front-vue/src/api/modules/email.ts#L212) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/emails/sync` | [email.ts:214](../../front-vue/src/api/modules/email.ts#L214) | API-10 / API-11 / API-12 | 匹配 |
| GET | `/email-sync-tasks/{id}` | [email.ts:215](../../front-vue/src/api/modules/email.ts#L215) | API-10 / API-11 / API-12 | 未列 |
| GET | `/email-templates` | [email.ts:216](../../front-vue/src/api/modules/email.ts#L216) | API-10 / API-11 / API-12 | 匹配 |
| GET | `/email-templates/{id}` | [email.ts:217](../../front-vue/src/api/modules/email.ts#L217) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-templates` | [email.ts:218](../../front-vue/src/api/modules/email.ts#L218) | API-10 / API-11 / API-12 | 匹配 |
| PUT | `/email-templates/{id}` | [email.ts:219](../../front-vue/src/api/modules/email.ts#L219) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/email-templates/{id}/duplicate` | [email.ts:220](../../front-vue/src/api/modules/email.ts#L220) | API-10 / API-11 / API-12 | 未列 |
| DELETE | `/email-templates/{id}` | [email.ts:221](../../front-vue/src/api/modules/email.ts#L221) | API-10 / API-11 / API-12 | 未列 |
| GET | `/email-campaigns` | [email.ts:223](../../front-vue/src/api/modules/email.ts#L223) | API-10 / API-11 / API-12 | 未列 |
| GET | `/email-campaigns/{id}` | [email.ts:224](../../front-vue/src/api/modules/email.ts#L224) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-campaigns` | [email.ts:225](../../front-vue/src/api/modules/email.ts#L225) | API-10 / API-11 / API-12 | 未列 |
| PUT | `/email-campaigns/{id}` | [email.ts:226](../../front-vue/src/api/modules/email.ts#L226) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-campaigns/check` | [email.ts:227](../../front-vue/src/api/modules/email.ts#L227) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-campaigns/{id}/pause` | [email.ts:228](../../front-vue/src/api/modules/email.ts#L228) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-campaigns/{id}/resume` | [email.ts:229](../../front-vue/src/api/modules/email.ts#L229) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-campaigns/{id}/cancel` | [email.ts:230](../../front-vue/src/api/modules/email.ts#L230) | API-10 / API-11 / API-12 | 未列 |
| GET | `/email-send-jobs` | [email.ts:232](../../front-vue/src/api/modules/email.ts#L232) | API-10 / API-11 / API-12 | 未列 |
| GET | `/email-send-jobs/{id}` | [email.ts:233](../../front-vue/src/api/modules/email.ts#L233) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-send-jobs/{id}/cancel` | [email.ts:234](../../front-vue/src/api/modules/email.ts#L234) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-send-jobs/{id}/reconcile` | [email.ts:235](../../front-vue/src/api/modules/email.ts#L235) | API-10 / API-11 / API-12 | 未列 |
| POST | `/email-send-jobs/{id}/retry` | [email.ts:236](../../front-vue/src/api/modules/email.ts#L236) | API-10 / API-11 / API-12 | 未列 |
| GET | `/emails` | [email.ts:238](../../front-vue/src/api/modules/email.ts#L238) | API-10 / API-11 / API-12 | 匹配 |
| GET | `/emails/{id}` | [email.ts:239](../../front-vue/src/api/modules/email.ts#L239) | API-10 / API-11 / API-12 | 匹配 |
| POST | `/emails/{id}/read` | [email.ts:240](../../front-vue/src/api/modules/email.ts#L240) | API-10 / API-11 / API-12 | 未列 |
| POST | `/emails/{id}/mark-handled` | [email.ts:241](../../front-vue/src/api/modules/email.ts#L241) | API-10 / API-11 / API-12 | 未列 |
| POST | `/emails/{id}/resolve-association` | [email.ts:242](../../front-vue/src/api/modules/email.ts#L242) | API-10 / API-11 / API-12 | 未列 |
| GET | `/suppressions` | [email.ts:245](../../front-vue/src/api/modules/email.ts#L245) | API-10 / API-11 / API-12 | 未列 |
| POST | `/suppressions` | [email.ts:247](../../front-vue/src/api/modules/email.ts#L247) | API-10 / API-11 / API-12 | 未列 |
| DELETE | `/suppressions/{id}` | [email.ts:249](../../front-vue/src/api/modules/email.ts#L249) | API-10 / API-11 / API-12 | 未列 |
| GET | `/followups/today` | [followup.ts:68](../../front-vue/src/api/modules/followup.ts#L68) | API-13 | 匹配 |
| GET | `/followups/overdue` | [followup.ts:69](../../front-vue/src/api/modules/followup.ts#L69) | API-13 | 匹配 |
| GET | `/followups/calendar` | [followup.ts:70](../../front-vue/src/api/modules/followup.ts#L70) | API-13 | 未列 |
| GET | `/followups/{id}` | [followup.ts:71](../../front-vue/src/api/modules/followup.ts#L71) | API-13 | 未列 |
| POST | `/followups` | [followup.ts:72](../../front-vue/src/api/modules/followup.ts#L72) | API-13 | 匹配 |
| PUT | `/followups/{id}` | [followup.ts:73](../../front-vue/src/api/modules/followup.ts#L73) | API-13 | 匹配 |
| POST | `/followups/{id}/complete` | [followup.ts:74](../../front-vue/src/api/modules/followup.ts#L74) | API-13 | 匹配 |
| POST | `/followups/{id}/pause` | [followup.ts:75](../../front-vue/src/api/modules/followup.ts#L75) | API-13 | 匹配 |
| POST | `/followups/{id}/resume` | [followup.ts:76](../../front-vue/src/api/modules/followup.ts#L76) | API-13 | 未列 |
| POST | `/followups/{id}/cancel` | [followup.ts:77](../../front-vue/src/api/modules/followup.ts#L77) | API-13 | 匹配 |
| POST | `/followups/bulk` | [followup.ts:78](../../front-vue/src/api/modules/followup.ts#L78) | API-13 | 未列 |
| GET | `/followup-history` | [followup.ts:79](../../front-vue/src/api/modules/followup.ts#L79) | API-13 | 未列 |
| GET | `/followup-rules` | [followup.ts:80](../../front-vue/src/api/modules/followup.ts#L80) | API-13 | 匹配 |
| POST | `/followup-rules` | [followup.ts:81](../../front-vue/src/api/modules/followup.ts#L81) | API-13 | 匹配 |
| PUT | `/followup-rules/{id}` | [followup.ts:82](../../front-vue/src/api/modules/followup.ts#L82) | API-13 | 未列 |
| DELETE | `/followup-rules/{id}` | [followup.ts:83](../../front-vue/src/api/modules/followup.ts#L83) | API-13 | 未列 |
| GET | `/opportunities` | [sales.ts:42](../../front-vue/src/api/modules/sales.ts#L42) | API-16 | 未列 |
| GET | `/opportunities/{id}` | [sales.ts:43](../../front-vue/src/api/modules/sales.ts#L43) | API-16 | 未列 |
| POST | `/opportunities` | [sales.ts:44](../../front-vue/src/api/modules/sales.ts#L44) | API-16 | 未列 |
| PUT | `/opportunities/{id}` | [sales.ts:45](../../front-vue/src/api/modules/sales.ts#L45) | API-16 | 未列 |
| GET | `/rfqs` | [sales.ts:47](../../front-vue/src/api/modules/sales.ts#L47) | API-16 | 未列 |
| GET | `/rfqs/{id}` | [sales.ts:48](../../front-vue/src/api/modules/sales.ts#L48) | API-16 | 未列 |
| GET | `/rfqs/prefill` | [sales.ts:49](../../front-vue/src/api/modules/sales.ts#L49) | API-16 | 未列 |
| POST | `/rfqs` | [sales.ts:50](../../front-vue/src/api/modules/sales.ts#L50) | API-16 | 未列 |
| PUT | `/rfqs/{id}` | [sales.ts:51](../../front-vue/src/api/modules/sales.ts#L51) | API-16 | 未列 |
| GET | `/quotations` | [sales.ts:53](../../front-vue/src/api/modules/sales.ts#L53) | API-16 | 未列 |
| GET | `/quotations/{id}` | [sales.ts:54](../../front-vue/src/api/modules/sales.ts#L54) | API-16 | 未列 |
| POST | `/quotations` | [sales.ts:55](../../front-vue/src/api/modules/sales.ts#L55) | API-16 | 未列 |
| PUT | `/quotations/{id}` | [sales.ts:56](../../front-vue/src/api/modules/sales.ts#L56) | API-16 | 未列 |
| POST | `/quotations/{id}/status` | [sales.ts:57](../../front-vue/src/api/modules/sales.ts#L57) | API-16 | 未列 |
| GET | `/settings` | [settings.ts:41](../../front-vue/src/api/modules/settings.ts#L41) | API-17 | 未列 |
| PUT | `/settings/general` | [settings.ts:44](../../front-vue/src/api/modules/settings.ts#L44) | API-17 | 未列 |
| PUT | `/settings/followup` | [settings.ts:47](../../front-vue/src/api/modules/settings.ts#L47) | API-17 | 未列 |
| PUT | `/settings/ai` | [settings.ts:50](../../front-vue/src/api/modules/settings.ts#L50) | API-17 | 未列 |
| POST | `/settings/ai/test` | [settings.ts:53](../../front-vue/src/api/modules/settings.ts#L53) | API-17 | 未列 |
| GET | `/backups` | [settings.ts:56](../../front-vue/src/api/modules/settings.ts#L56) | API-17 | 未列 |
| POST | `/backups` | [settings.ts:59](../../front-vue/src/api/modules/settings.ts#L59) | API-17 | 未列 |
| GET | `/exports/{dataset}` | [settings.ts:62](../../front-vue/src/api/modules/settings.ts#L62) | API-17 | 未列 |

## 旧原稿里没有直接 Vue 调用的路由

以下条目进入 API-00 范围登记。保留旧需求的验收追踪，按历史调用方、业务必需性以及拟采用的替代流程确定实现时点。

- `POST /crawl-tasks`
- `POST /customs/search`
- `POST /emails/batch-send`
- `GET /emails/events`
- `GET /dashboard/email-stats`

## 设计上新增但本次扫描未命中

- `GET /auth/csrf`、`GET /auth/me`、`POST /auth/refresh` 用于正式登录和会话恢复，见 API-03。
- 所有新增审批、能力检测、导出、板列查询和下载接口在相关任务内冻结后加入清单。
