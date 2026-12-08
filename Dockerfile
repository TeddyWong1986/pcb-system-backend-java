# PCB Lead Intelligence —— Java 后端镜像
#
# 一个镜像承担三种角色，靠 app.role 选择（见 PcbLeadIntelligenceApplication）：
#   api       常驻 HTTP 服务（Servlet 容器）
#   worker    常驻后台消费者（无 HTTP）
#   migration 一次性执行 Flyway 后以退出码结束
# 因此 Compose 里迁移容器与 API 容器使用**同一个 image**，只是 command 不同，
# 避免「迁移跑的是另一份代码」这类只有上线才暴露的漂移。
#
# 构建：docker build -t pcb-java:<git-sha> backend-java
# 多阶段 + Maven Wrapper，构建阶段不依赖宿主机是否装了 Maven/JDK。

FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace

# 先只复制依赖描述文件，让 pom.xml 不变时这一层命中缓存，源码改动不必重新下载依赖。
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw \
    && ./mvnw -B -q -DskipTests dependency:go-offline

# 再复制源码做真正构建。测试在 CI（.\mvnw.cmd -B verify）跑，镜像内只打包。
COPY src/ src/
RUN ./mvnw -B -q -DskipTests package \
    && test -f target/pcb-lead-intelligence.jar

FROM eclipse-temurin:21-jre-jammy AS runtime

# curl 只用于容器健康检查（Compose healthcheck 调 Actuator readiness），装完立刻清缓存。
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# 非 root 运行：容器被攻破时拿不到写权限。uid/gid 固定，便于挂载卷时对权限。
RUN groupadd --system --gid 1001 app \
    && useradd --system --uid 1001 --gid app --no-create-home --home-dir /app app

WORKDIR /app
COPY --from=build --chown=1001:1001 /workspace/target/pcb-lead-intelligence.jar /app/app.jar

# 镜像以 git SHA 标记，便于把线上容器对回具体提交（Q-02 的可追溯性要求）。
ARG GIT_SHA=unknown
LABEL org.opencontainers.image.title="pcb-lead-intelligence-backend" \
      org.opencontainers.image.description="PCB Lead Intelligence Java backend (api / worker / migration)" \
      org.opencontainers.image.revision="${GIT_SHA}" \
      org.opencontainers.image.base.name="eclipse-temurin:21-jre-jammy"

USER 1001:1001
EXPOSE 8080

# MaxRAMPercentage 让 JVM 跟随容器内存上限，而不是宿主机的物理内存。
# 显式 -Duser.timezone=UTC：审计时间戳一律 UTC，不随宿主时区漂移。
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC -Dfile.encoding=UTF-8"

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
