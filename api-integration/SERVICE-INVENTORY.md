# 服务数量和部署边界

2026-12-06 规划。服务数按持续运行的逻辑组件计，一种服务部署多个副本仍计 1。Compose 中一次性容器项、Kubernetes Job 和环境既有能力单独列出。

| 阶段 | 持续运行服务 | 一次性/定时任务 | 说明 |
|---|---:|---|---|
| M0 文档与契约 | 0 | 0 | 当前阶段只整理文档 |
| M1 登录到 CRM | **4** | Flyway 迁移 1 项 | Nginx + Vue、Java API、PostgreSQL、Redis。基础 Compose 共 5 个服务定义，其中迁移成功后退出 |
| M2 采集到 CRM | **7** | Flyway 迁移 1 项 | 在 M1 上增加 Java Worker、采集 Worker、Kafka。基础 Compose 共 8 个服务定义，采集联调可单独开启 HTTP 仿真夹具 |
| M3 邮件与部署 | **7** | Flyway Job；备份 Job/CronJob 按环境负责方配置 | 邮件发送、收件和跟进调度由 Java Worker 承载。联调 test profile 在 7 个上增加 2 个持续运行夹具，共 9 个，连迁移为 10 个 Compose 服务定义 |
| M4 扩展 | **7** | 同 M3 | AI、海关、Sales 和 Analytics 使用既有 API/Worker。外部模型、海关、邮箱由供应商提供 |

## 七个常驻组件

| # | 服务 | 职责 | K8s 或生产形态 |
|---|---|---|---|
| 1 | `pcb-web` | Nginx 托管 Vue 产物，反向代理同源 `/api/v1`，支持 SPA 深链接 | Web Deployment + Service，环境 Ingress 提供入口 |
| 2 | `pcb-api` | Java 21、Spring Boot 3、Spring MVC、Security/JWT、业务 API、MyBatis-Plus | API Deployment + 内部 Service |
| 3 | `pcb-worker` | Java Worker，执行 Outbox、消费结果、投递与收信、跟进及长任务 | Worker Deployment，复用 API 构建产物和镜像，按角色启用；探针由 Pod 访问 |
| 4 | `pcb-collector` | 独立 Python 采集 Worker，访问授权来源，向 Kafka 反馈进度及结果 | Collector Deployment，独立镜像，业务数据经 Java 入库 |
| 5 | `postgres` | 业务数据、会话、作业、Outbox/Inbox、审计 | 环境提供托管/已有 PostgreSQL，开发使用 Compose 容器 |
| 6 | `redis` | 限流及可重建缓存 | 环境提供 Redis，开发使用 Compose 容器 |
| 7 | `kafka` | 任务和结果事件 | 本地单节点 KRaft，生产使用已有/托管集群，broker/controller 数量按环境另记 |

完整业务部署包含 **4 个应用进程角色和 3 个基础设施服务**。其中 Java 有 **2 个运行角色、1 个后端构建产物**。当前方案由 API 进程承载 CRM、邮件设置、跟进、AI、销售、报表等 HTTP 入口，Worker 承载相应后台任务。这些业务模块随所属进程发布。

## 单独计数的部署项

- **Kubernetes**。生产依赖由环境提供时，应用仓库规划 4 个 Deployment、默认 2 个 Service 对象（Web/API）、1 个 Ingress 资源与每版 1 个迁移 Job。备份可用托管服务，或新增 1 个 CronJob。副本数、Ingress 控制器、副本调度与基础设施组件由环境容量决定。
- **联调夹具**。一个仿真 HTTP 源用于采集或模型，另一个测试邮件服务同时提供 SMTP 和 IMAP。选型需实际验证两个协议都可用，改为分别部署时测试环境常驻数相应多 1 个。
- **对象存储**。原始大文件和备份可用环境提供的对象存储。自行加入一个常驻对象存储时，完整服务数为 8。
- **镜像和清单**。预计 3 个应用镜像（Web、Java、Collector）。Dockerfile、Compose、Kubernetes manifests、备份与回退任务路径见 [部署方案](BACKEND-DEPLOYMENT.md)，验收编号由 [任务拆分](TASKS.md) 追踪。
