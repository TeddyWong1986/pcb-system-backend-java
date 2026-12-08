# PCB Lead Intelligence 前后端联调实施方案

基线日期 2026-12-06。适用于 `front-vue` 的 Vue 3 + TypeScript 工程。本文档组给出正式 API 的技术设计、实施顺序和验收证据要求，状态为设计提案。

按 [Java 单编号任务书](JAVA-IMPLEMENTATION-TASKS.md) 开发。先发送 `J00` 搭建工程与架构，完成后仅发送 `J01`、`J02` 等下一个编号。J 编号的完成证据归入原 API 工作包。

| 文档 | 用途 |
|---|---|
| [Java 单编号任务书](JAVA-IMPLEMENTATION-TASKS.md) | J00～J25 的启动指令、先读文件、改动范围、步骤、完成标准和验证命令 |
| [M1 契约冻结记录](M1-CONTRACT-FREEZE.md) | M1 范围、Owner/ID/时间/空值/分页/归档决策、错误键表、32 条接口定义、页面与用例对应、Vue 差异结论、M2～M4 边界（J01 交付，J02 起作为实现输入） |
| [API 对接规范](API-CONTRACT.md) | HTTP、JWT、Vue 改造、数据类型、重点流程和契约冻结方式 |
| [后端与部署方案](BACKEND-DEPLOYMENT.md) | Spring MVC 选型、JDBC、Kafka，以及 Compose/Kubernetes 交付 |
| [服务清单](SERVICE-INVENTORY.md) | M1 4 个常驻服务，完整方案 7 个，另计迁移、备份和测试夹具 |
| [Java 开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md) | 可复制的开发指令、简洁代码、受控异常、非空判断、N+1、版本与事务 |
| [Vue 接口盘点](ENDPOINT-INVENTORY.md) | 157 条 Method + 路径、Vue 调用位置、旧规范对照和实施任务 |
| [任务拆分](TASKS.md) / [子任务清单](SUBTASKS.md) | 22 个工作包、88 个可验收子任务、角色与依赖 |
| [进度记录](PROGRESS.md) | 逐任务完成比例、测试是否通过、证据和更新模板 |
| [测试与验收](TEST-PLAN.md) / [Vue 联合自检](VUE-SELF-CHECK.md) | 35 项验收用例、真实与 Mock 环境、F1～F10 映射和发布门槛 |
| [Java 测试报告](JAVA-TEST-REPORT.md) | 按 J 编号保存 Java、集成与 Chrome 实测结果 |
| [文档缺口与跟踪](DOCUMENT-GAPS.md) | 基于前端文档核对的缺口、补充位置及后续交付 |

## 实施顺序

1. 先把真实链路跑通。Compose 启动，Owner 登录和刷新会话，新增公司、联系人，刷新页面后从 PostgreSQL 读回。首批冻结登录、CRM 和通用协议。
2. 再接入采集。用受控供应商仿真源交付搜索 → Kafka → Worker → 原始数据 → 标准化 → 导入 CRM → 人工去重全链路，逐个验证真实来源。
3. 再接入邮件与跟进。先在测试邮箱验证审批、抑制和状态流转，尤其覆盖回复、退订和 SMTP 结果未知。Dashboard 指标用真实持久化记录对账。
4. 依据发布范围决定海关、AI、销售和扩展分析的上线批次，同时用 Kubernetes 验证同一镜像的滚动部署、备份恢复与回退。

## 与现有文档的关系

业务和验收依据沿用 [PRD](../../docs/PRD.md)、[验收规格](../../docs/ACCEPTANCE.md)、[邮件流程](../../docs/EMAIL-FLOW.md) 和 [TBD 登记册](../../docs/REQUIREMENTS-REVIEW.md)。本文档组采用 Kafka、Docker Compose 与 Kubernetes 的部署提案，Java HTTP 层建议使用 Spring MVC。该选择、同源 JWT、Outbox、类型收口和部署拆分的设计依据见 [后端与部署方案](BACKEND-DEPLOYMENT.md)。与 [旧架构](../../docs/ARCHITECTURE.md) 相关的产品待定项由 [API-00](TASKS.md) 追踪。

接口盘点采用 Vue 源码作为调用证据，接口字段以最终 OpenAPI 为验收依据。前端 Mock 阶段证据见 [前端测试报告](../../front-vue/docs/VUE-TEST-REPORT.md)，本轮实际执行结果见 [进度记录](PROGRESS.md)。
