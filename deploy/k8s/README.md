# deploy/k8s —— PCB Lead Intelligence Kubernetes 清单（API-19 / J19）

4 个应用 Deployment（Web/API/Worker/Collector）+ Service + Ingress + 迁移 Job +
NetworkPolicy + ConfigMap/Secret 引用。**base 一套清单，overlay 只做环境差异**。

```
deploy/k8s/
├── base/                  # 通用清单（namespace + 5 个 ServiceAccount、4 Deployment、
│                          #   2 Service、Ingress、迁移 Job、6 条 NetworkPolicy、ConfigMap）
│   ├── kustomization.yaml
│   ├── namespace.yaml         # Namespace + 5 个 ServiceAccount
│   ├── configmap.yaml          # pcb-config（非密运行时配置）
│   ├── secret.example.yaml     # Secret 模板（真实 Secret 由运维创建，不入库）
│   ├── api-deployment.yaml     # pcb-api（replicas 2）
│   ├── worker-deployment.yaml  # pcb-worker（replicas 2，Kafka 消费 + preStop sleep 10）
│   ├── collector-deployment.yaml # pcb-collector（replicas 1，无公网入站）
│   ├── web-deployment.yaml     # pcb-web（Nginx，runAsUser 101）
│   ├── migrate-job.yaml        # pcb-migrate（每版本一次，helm pre-upgrade hook）
│   ├── ingress.yaml            # TLS 入口：/api/v1→api，/→web
│   └── network-policy.yaml     # 最小网络暴露（6 条策略）
└── overlays/
    ├── staging/            # namespace pcb-staging、tag v0.0.0-staging、profile=staging
    └── prod/               # namespace pcb-prod、镜像按 digest 固定、正式 host
```

## 前置条件

1. 基础设施命名空间 `pcb-infra`（PostgreSQL/Redis/Kafka 由环境提供，Service DNS：
   `pcb-postgres.pcb-infra.svc.cluster.local:5432` 等，Secret 中已固定地址）。
2. Ingress Controller（ingress-nginx）已安装；`pcb-tls` Secret（证书）预注入。
3. 业务 Secret（口令只存 Secret，API-07.03）：

   ```bash
   kubectl create secret generic pcb-secrets -n <ns> --dry-run=client -o yaml \
     --from-literal=DB_URL='jdbc:postgresql://pcb-postgres.pcb-infra.svc.cluster.local:5432/pcb' \
     --from-literal=DB_USERNAME=pcb_app --from-literal=DB_PASSWORD='***' \
     --from-literal=REDIS_PASSWORD='***' --from-literal=KAFKA_SASL_PASSWORD='***' \
     --from-literal=JWT_SIGNING_KEY='***' --from-literal=SMTP_PASSWORD='***' \
     --from-literal=IMAP_PASSWORD='***' | kubectl apply -f -
   ```

## 部署顺序（每版本一次）

```bash
# 1) 渲染校验（本仓库已验证：staging/prod 各 20 个文档全部渲染通过）
kubectl kustomize deploy/k8s/overlays/staging > /tmp/staging.yaml
kubectl kustomize deploy/k8s/overlays/prod   > /tmp/prod.yaml

# 2) 迁移 Job 先行（FLYWAY_ENABLED=true；失败即阻断发布，Q-29）
kubectl apply -f /tmp/prod.yaml   # Helm 场景：pre-upgrade hook 自动先跑 Job

# 3) 观察迁移 Job 成功后再滚动应用（Deployment 才真正生效）
kubectl -n pcb-prod rollout status deployment/pcb-api deployment/pcb-worker
```

- 镜像**按 digest 固定**（prod overlay `images[].digest`），发布前替换为真实
  `@sha256:…`，禁止 `latest`。
- 滚动策略：`maxUnavailable=0, maxSurge=1` —— 旧 Pod 在新 Pod Ready（readiness
  含 DB/Kafka 检查）后才终止；Worker `preStop sleep 10` + `terminationGracePeriod
  45s` 等在途 Kafka 消费与 SMTP 交互收尾，`server.shutdown=graceful` 完成
  Spring 优雅停止。
- **租约接管**：长任务租约列（`lease_owner/lease_expires_at`）在 Pod 重启后由
  `takeoverLease` 条件接管（`FOR UPDATE status='RUNNING'` 守卫），不会双写
  （见 J18 备份作业实现口径）。

## 回退流程（Q-30）

```bash
# 1) 应用回退（Deployment 各自回上一版本 digest；Ingress/Service 无需回退）
kubectl -n pcb-prod rollout undo deployment/pcb-api
kubectl -n pcb-prod rollout undo deployment/pcb-worker
kubectl -n pcb-prod rollout undo deployment/pcb-web
kubectl -n pcb-prod rollout undo deployment/pcb-collector

# 2) 数据库不回退：本版本迁移为 expand（只加不删），旧版本代码与新 schema 兼容，
#    因此先回代码即可；如需回退 schema，须运维按版本化 SQL 手工执行收缩脚本
#    （发布窗口内未做 contract，contract 留给后续版本）。
```

## 验证与演练清单（完成标准）

| 项 | 命令/证据 | 状态 |
| --- | --- | --- |
| 清单渲染 | `kubectl kustomize deploy/k8s/overlays/{staging,prod}` 各 20 文档通过 | ✅ 本机已验证 |
| 迁移 Job | 每版本一次、失败阻断（helm pre-upgrade hook + backoffLimit 0） | ✅ 清单就绪 |
| 就绪探针 | `/actuator/health/readiness`（含 DB/Kafka 组件） | ✅ 清单就绪 |
| 滚动兼容 | maxUnavailable=0 + Worker preStop/优雅停止/租约接管 | ✅ 清单就绪（J18 租约实现） |
| 回退流程 | `rollout undo` ×4 + expand-only 迁移说明 | ✅ 本文档 |
| dry-run/真实集群 | 本环境**无集群连接**（kubectl 有 client 无 kubeconfig），`kubectl apply --dry-run=server` 无法执行 | ⚠️ 如实报告，待有集群环境补验 |

## 网络策略口径（6 条）

1. `allow-business-ingress`：仅 ingress-nginx 命名空间与同命名空间 Pod 可达 8080。
2. `api-to-postgres` / `app-to-redis` / `app-to-kafka`：出站仅 `pcb-infra` 命名空间
   对应端口（5432/6379/9092）。
3. `worker-egress-allowlist`：Worker/Collector 出站仅集群内服务 + DNS；无公网直连
   （采集对外数据源经 Java 侧代理策略 Q-31/API-19.04）。
4. `migrate-to-postgres`：迁移 Job 仅连 PostgreSQL。

未匹配任何 allow 的流量一律拒绝（NetworkPolicy 白名单语义）。
