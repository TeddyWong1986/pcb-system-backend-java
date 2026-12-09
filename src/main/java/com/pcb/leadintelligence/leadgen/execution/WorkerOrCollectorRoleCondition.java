package com.pcb.leadintelligence.leadgen.execution;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 角色条件：仅 worker / collector 角色装配 HTTP 采集执行器。
 *
 * <p>不用 {@code @ConditionalOnExpression}：SpEL 里的 {@code ${app.role:api}}
 * 占位符在某些测试上下文（属性源顺序差异）下解析失败会抛
 * {@code BeanExpressionException: Expression parsing failed}，显式读属性更稳。
 */
public class WorkerOrCollectorRoleCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String role = context.getEnvironment().getProperty("app.role", "api");
        return "worker".equals(role) || "collector".equals(role);
    }
}
