package com.pcb.leadintelligence.auth.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * {@code --init-owner} 命令行入口。
 *
 * <p>只在显式开启时装配（{@code app.init-owner.enabled=true}，由 {@code --init-owner} 参数注入）：
 * 初始化是一次性运维动作，绝不能跟着每次正常启动顺带执行——否则容器重启一次就会去改一次账号。
 *
 * <p>完成后**显式退出并给出退出码**，与迁移角色同一套约定：部署脚本靠退出码判断成败，
 * 而不是去翻日志里有没有「已创建」。
 */
@Component
@ConditionalOnProperty(name = "app.init-owner.enabled", havingValue = "true")
public class OwnerInitRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OwnerInitRunner.class);

    /** 初始化失败时的退出码：与迁移失败区分开，便于部署脚本给出不同提示。 */
    static final int EXIT_FAILURE = 2;

    private final OwnerBootstrapService bootstrapService;

    private final OwnerInitProperties properties;

    private final ConfigurableApplicationContext context;

    public OwnerInitRunner(OwnerBootstrapService bootstrapService,
                           OwnerInitProperties properties,
                           ConfigurableApplicationContext context) {
        this.bootstrapService = bootstrapService;
        this.properties = properties;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        int exitCode;
        try {
            OwnerBootstrapService.Outcome outcome = bootstrapService.run();
            log.info("Owner 初始化完成：{}", OwnerBootstrapService.describe(outcome, properties.getEmail()));
            exitCode = 0;
        } catch (RuntimeException ex) {
            // 只打印异常消息，不打印堆栈里的参数值：消息里已经刻意不含密码。
            log.error("Owner 初始化失败：{}", ex.getMessage());
            exitCode = EXIT_FAILURE;
        }
        int finalCode = exitCode;
        System.exit(SpringApplication.exit(context, () -> finalCode));
    }
}
