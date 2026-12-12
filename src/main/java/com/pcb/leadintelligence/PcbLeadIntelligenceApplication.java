package com.pcb.leadintelligence;

import com.pcb.fixture.MockUpstreamApplication;
import com.pcb.leadintelligence.platform.role.RunRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;

import java.util.ArrayList;
import java.util.List;

/**
 * 后端唯一启动入口。同一个 Java 产物按 {@code app.role} 承担 API、Worker、采集、迁移或夹具角色。
 *
 * <p>角色必须在 Spring 上下文刷新前确定，因为 Worker 与迁移角色不需要 Servlet 容器。
 * 角色来源优先级：命令行 {@code --app.role=...} → 系统属性/环境变量（{@code app.role} /
 * {@code APP_ROLE}）→ 默认 {@code api}。
 *
 * <p>非 API 角色会自动追加同名 profile（{@code worker} / {@code migration}），把该角色的
 * 专属配置（常驻、只跑 Flyway、不暴露 HTTP）绑在角色上而不是绑在部署脚本上——少一处可以写错的地方。
 * API 角色不追加 profile，因此默认落在骨架 profile {@code local}；生产环境用
 * {@code SPRING_PROFILES_ACTIVE=prod} 覆盖。夹具角色（{@code mock-upstream}）改用
 * {@link MockUpstreamApplication} 启动，只装配夹具控制器，见 {@link #applicationSourceFor}。
 *
 * <p>迁移角色启动后会**显式退出**并给出退出码：Compose / K8s 的 Job 靠退出码判定迁移成败，
 * 依赖「上下文自然结束」既不可读也不可靠。
 *
 * <p>Owner 初始化是一次性运维命令，用 {@code --init-owner} 触发（见 {@link #normalizeInitOwnerArgs}）。
 * 它不占用一个运行角色：初始化本身要连数据库、要用 Spring 的密码编码器，但不需要 Servlet 容器，
 * 因此只是把 Web 类型降成 {@code NONE} 并让命令自己退出。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PcbLeadIntelligenceApplication {

    private static final Logger log = LoggerFactory.getLogger(PcbLeadIntelligenceApplication.class);

    /** 初始化命令的短参数前缀，会被改写成 {@code --app.init-owner.*}。 */
    private static final String INIT_OWNER_PREFIX = "--init-owner";

    private static final String INIT_OWNER_NAMESPACE = "--app.init-owner";

    public static void main(String[] args) {
        String[] normalizedArgs = normalizeInitOwnerArgs(args);
        boolean initOwner = isInitOwner(normalizedArgs);
        RunRole role = resolveRole(normalizedArgs);
        SpringApplication application = new SpringApplication(applicationSourceFor(role));
        application.setWebApplicationType(initOwner ? WebApplicationType.NONE : webApplicationTypeFor(role));
        String[] profiles = additionalProfilesFor(role);
        if (profiles.length > 0) {
            application.setAdditionalProfiles(profiles);
        }
        ConfigurableApplicationContext context = application.run(normalizedArgs);
        if (exitsAfterStartup(role)) {
            // 走到这里说明 Flyway 已完成（启动期失败会直接抛异常、进程非 0 退出）。
            int exitCode = SpringApplication.exit(context, () -> 0);
            log.info("迁移角色完成，进程以退出码 {} 结束", exitCode);
            System.exit(exitCode);
        }
    }

    /**
     * 把 {@code --init-owner} 与 {@code --init-owner.xxx=v} 改写成 {@code --app.init-owner.*}。
     *
     * <p>为什么不直接要求运维写全 {@code --app.init-owner.email}：任务书约定的入口就是
     * {@code --init-owner}，让人多敲一段前缀只会多一种敲错的方式。改写发生在这里而不是靠
     * 额外注册一个属性源，是因为 Spring 只认 {@code --key=value} 形式，
     * 裸 {@code --init-owner} 会被当成一个值为空串的属性，无法映射到布尔开关。
     */
    static String[] normalizeInitOwnerArgs(String[] args) {
        if (args == null || args.length == 0) {
            return args == null ? new String[0] : args;
        }
        List<String> normalized = new ArrayList<>(args.length);
        for (String arg : args) {
            if (arg == null) {
                continue;
            }
            if (INIT_OWNER_PREFIX.equals(arg)) {
                normalized.add(INIT_OWNER_NAMESPACE + ".enabled=true");
            } else if (arg.startsWith(INIT_OWNER_PREFIX + ".")) {
                normalized.add(INIT_OWNER_NAMESPACE + arg.substring(INIT_OWNER_PREFIX.length()));
            } else {
                normalized.add(arg);
            }
        }
        return normalized.toArray(String[]::new);
    }

    /** 是否本次启动只是跑 Owner 初始化。 */
    static boolean isInitOwner(String[] args) {
        if (args == null) {
            return false;
        }
        for (String arg : args) {
            if (arg != null && arg.startsWith(INIT_OWNER_NAMESPACE + ".enabled=")) {
                return Boolean.parseBoolean(arg.substring((INIT_OWNER_NAMESPACE + ".enabled=").length()));
            }
        }
        return false;
    }

    static WebApplicationType webApplicationTypeFor(RunRole role) {
        return role == RunRole.API || role == RunRole.MOCK_UPSTREAM
                ? WebApplicationType.SERVLET
                : WebApplicationType.NONE;
    }

    /**
     * 启动源：夹具角色用只扫一个包的 {@link MockUpstreamApplication}，其余角色共用一个入口。
     *
     * <p>角色必须在这里就决定启动源，因为组件扫描范围是注解上的静态声明，
     * 进了 Spring 上下文就没有「先扫描再回退」的机会。
     */
    static Class<?> applicationSourceFor(RunRole role) {
        return role == RunRole.MOCK_UPSTREAM
                ? MockUpstreamApplication.class
                : PcbLeadIntelligenceApplication.class;
    }

    static String[] additionalProfilesFor(RunRole role) {
        return role == RunRole.API ? new String[0] : new String[] {role.value()};
    }

    /** 一次性角色：启动流程跑完即退出，而不是常驻。目前只有迁移。 */
    static boolean exitsAfterStartup(RunRole role) {
        return role == RunRole.MIGRATION;
    }

    static RunRole resolveRole(String[] args) {
        if (args != null) {
            for (String arg : args) {
                if (arg != null && arg.startsWith("--app.role=")) {
                    return RunRole.from(arg.substring("--app.role=".length()));
                }
            }
        }
        return RunRole.from(new StandardEnvironment().getProperty("app.role", RunRole.API.value()));
    }
}
