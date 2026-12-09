package com.pcb.leadintelligence.leadgen.execution;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 角色条件：仅 api 角色装配桩采集执行器（与 {@link WorkerOrCollectorRoleCondition} 互补）。
 *
 * <p>同样不用 {@code @ConditionalOnExpression}，理由见 {@link WorkerOrCollectorRoleCondition}。
 */
public class ApiRoleCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String role = context.getEnvironment().getProperty("app.role", "api");
        return "api".equals(role);
    }
}
