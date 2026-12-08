package com.pcb.leadintelligence.platform.observability;

import com.pcb.leadintelligence.platform.role.RunRoleHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 启动完成时打印一次运行摘要：进程到底以哪个角色、哪些 profile 跑起来。
 *
 * <p>容器编排里最容易出错的就是「镜像启动了，但跑的是错误角色」，这条日志让该问题一眼可见。
 * 这里只打印角色、profile、Java 版本，不打印任何连接串或凭据。
 */
@Component
public class StartupRoleLogger {

    private static final Logger log = LoggerFactory.getLogger(StartupRoleLogger.class);

    private final RunRoleHolder runRoleHolder;
    private final Environment environment;

    public StartupRoleLogger(RunRoleHolder runRoleHolder, Environment environment) {
        this.runRoleHolder = runRoleHolder;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        List<String> profiles = Arrays.asList(environment.getActiveProfiles());
        // 日志正文保持 ASCII：容器日志常被重定向到非 UTF-8 终端，中文会变成 "????"。
        log.info("PCB Lead Intelligence started role={} profiles={} java={}",
                runRoleHolder.role().value(),
                profiles.isEmpty() ? List.of(environment.getDefaultProfiles()) : profiles,
                System.getProperty("java.version"));
    }
}
