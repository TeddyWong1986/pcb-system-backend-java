package com.pcb.leadintelligence.leadgen.execution;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 角色条件：除 worker / collector 之外的角色装配桩采集执行器（与 {@link WorkerOrCollectorRoleCondition} 互补）。
 *
 * <p>除 api 外，migration（一次性 Flyway 任务）与 mock-upstream（夹具进程）也会加载
 * {@code CrawlTaskService} / {@code CrawlResultListener}，此前只给 api 装配桩执行器，
 * 导致这两个角色在上下文刷新阶段因「No qualifying bean of type CrawlExecutor」启动失败：
 * 迁移本身已成功，但进程退出码为 1，部署脚本会把这次发布判为失败（J24 回归发现）。
 *
 * <p>同样不用 {@code @ConditionalOnExpression}，理由见 {@link WorkerOrCollectorRoleCondition}。
 */
public class StubCrawlExecutorRoleCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String role = context.getEnvironment().getProperty("app.role", "api");
        return !"worker".equals(role) && !"collector".equals(role);
    }
}
