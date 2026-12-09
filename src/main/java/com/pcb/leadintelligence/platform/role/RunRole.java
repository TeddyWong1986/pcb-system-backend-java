package com.pcb.leadintelligence.platform.role;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * 运行角色。一个镜像/产物，三种进程职责：
 *
 * <ul>
 *   <li>{@link #API}：Spring MVC 对外接口（Servlet 栈）。
 *   <li>{@link #WORKER}：异步作业与 Kafka 消费，不监听 HTTP 端口。
 *   <li>{@link #COLLECTOR}：独立采集 Worker（J11），无 HTTP，只写 raw_data。
 *   <li>{@link #MOCK_UPSTREAM}：仿真供应商 REST 夹具（J11），仅 Servlet HTTP，无数据源。
 *   <li>{@link #MIGRATION}：一次性 Flyway 迁移任务，完成后退出。
 * </ul>
 */
public enum RunRole {

    API("api"),
    WORKER("worker"),
    COLLECTOR("collector"),
    MOCK_UPSTREAM("mock-upstream"),
    MIGRATION("migration");

    private final String value;

    RunRole(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /**
     * 解析角色字符串，大小写与首尾空白不敏感。
     *
     * @throws IllegalArgumentException 角色无法识别时快速失败，避免进程以错误职责静默运行
     */
    public static RunRole from(String raw) {
        String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return find(normalized)
                .orElseThrow(() -> new IllegalArgumentException(
                        "未知运行角色 '" + raw + "'，可选值：" + Arrays.toString(values()).toLowerCase(Locale.ROOT)
                                + "（对应 app.role / APP_ROLE）"));
    }

    public static Optional<RunRole> find(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (RunRole role : values()) {
            if (role.value.equals(normalized)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }
}
