package com.pcb.leadintelligence.platform.role;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 当前进程的运行角色。构造注入 {@link Environment}，避免在业务代码里到处读配置键。
 */
@Component
public class RunRoleHolder {

    private final RunRole role;

    public RunRoleHolder(Environment environment) {
        this.role = RunRole.from(environment.getProperty("app.role", RunRole.API.value()));
    }

    public RunRole role() {
        return role;
    }

    public boolean isApi() {
        return role == RunRole.API;
    }

    public boolean isWorker() {
        return role == RunRole.WORKER;
    }

    public boolean isMigration() {
        return role == RunRole.MIGRATION;
    }
}
