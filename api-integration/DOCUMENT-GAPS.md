# 文档缺口与跟踪

2026-12-06 核对了 [UI 规范](../../front-vue/docs/UI-DESIGN-SYSTEM.md)、[前端进度](../../front-vue/docs/VUE-PROGRESS.md)、[前端测试](../../front-vue/docs/VUE-TEST-REPORT.md) 与后端设计稿。每项指向补写文档或后续交付。

| 缺口 | 本轮补齐的位置 | 余下交付与任务 |
|---|---|---|
| 前端任务书有统一完成标准，Java 缺少同等实现指令 | [Java 开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md) 提供可复制指令、分层、错误处理、空值、分页、性能和交付规则 | API-01 落实版本和构建检查，API-20 设置 CI 验证 |
| WebFlux 与 JDBC 的实现复杂度，以及实际部署数量 | [部署方案](BACKEND-DEPLOYMENT.md) 定首期 MVC 提案与连接预算，[服务清单](SERVICE-INVENTORY.md) 区分生产、开发、测试和 Job | API-01 运行数据验证，API-18/19 提交实际部署配置 |
| 原任务粗粒度，百分比和测试结果缺少统一口径 | [子任务清单](SUBTASKS.md)、[进度台账](PROGRESS.md) 补充验收证据、完成分母与测试状态 | 每个实施任务持续更新 |
| 生产 Vue 联合验收无独立入口，现有 F1～F10 跑 Mock | [Vue 自检](VUE-SELF-CHECK.md) 补充分环境验收、F/Q 映射、失败与复跑记录 | API-20 交付真实 Playwright 配置、隔离夹具和阶段报告 |
| 现有冒烟路由需同步，浏览器范围主要为 Chromium | [Vue 自检](VUE-SELF-CHECK.md) 增加路由清单核对、宽度/无障碍和浏览器矩阵 | API-20 将路由同步、浏览器选择和 Q-33/Q-34 纳入流水线 |
| 大页查询及行级关联的数据库证据缺失，空值语义分散 | [开发指令](JAVA-DEVELOPMENT-INSTRUCTIONS.md) 和 Q-31/Q-32 增加批量查询、SQL 次数和参数边界验证 | API-02/05/06 等冻结字段与查询预算，并附执行证据 |
| Vue 可适配数据结构，待机器可验证的规范与变更策略 | [API 契约](API-CONTRACT.md) 规定 OpenAPI、生成类型、兼容和临时适配 | API-02 生成 M1 OpenAPI、接口字段映射与错误码表；API-04 实施时随 Kafka 交付事件 schema、重试/死信约定 |
| 已知真实环境未覆盖项 | [测试计划](TEST-PLAN.md) 保留真实授权、邮件、AI、恢复和容量门槛 | API-07/09/10/12/15/17 验证供应商、时区/限额、AI 外发和备份；XLSX 跟踪 TBD-24 |
| 数据库正式迁移、监控与运维手册仍待交付 | [部署方案](BACKEND-DEPLOYMENT.md) 记录 Flyway 原则、探针、发布与恢复要求 | API-04 提交迁移与关键索引说明，API-19/21 提交部署、恢复、告警和上线/回退运行手册 |

旧业务待决项仍以 [TBD 登记册](../../docs/REQUIREMENTS-REVIEW.md) 为准。特别追踪邮件审批与真实 SMTP/IMAP、抑制权限、AI 证据和外传范围、备份 RPO/RTO。现有 Vue 演示规则用于回归和识别差异。正式语义由对应工作包的契约与验收确定。
