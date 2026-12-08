package com.pcb.leadintelligence.auth.bootstrap;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Owner 初始化命令的参数（前缀 {@code app.init-owner}）。
 *
 * <p>对应 M1-CONTRACT-FREEZE.md 的 D-M1-02：**仓库里不出现任何默认管理员密码**，
 * Owner 只能由部署者显式执行一次初始化命令创建。
 *
 * <p>密码刻意**不做命令行参数**：命令行会进入 shell 历史、进程列表（{@code ps}）和容器编排的
 * 审计日志，这三处都不可撤销。只接受环境变量或密码文件。
 */
@ConfigurationProperties(prefix = "app.init-owner")
public class OwnerInitProperties {

    /** 要创建（或重置）的 Owner 邮箱。 */
    private String email;

    /** 显示名，可空。 */
    private String displayName = "Owner";

    /**
     * 密码来源：环境变量名（默认 {@code PCB_OWNER_PASSWORD}）或文件路径。
     *
     * <p>两者都支持是因为部署方式不同：Compose 用环境变量方便，K8s 用 Secret 挂文件更安全。
     */
    private String passwordEnv = "PCB_OWNER_PASSWORD";

    private String passwordFile;

    /**
     * 已存在时是否重置密码（等价于 D-M1-03 的「运维侧重置」）。
     *
     * <p>默认 {@code false}：初始化命令被误跑第二次时应该什么都不做，而不是悄悄改掉密码。
     */
    private boolean resetPassword = false;

    /** 密码最短长度。比登录接口的 8 位更严：这是整个系统的唯一入口。 */
    private int minPasswordLength = 12;

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getPasswordEnv() {
        return passwordEnv;
    }

    public void setPasswordEnv(String passwordEnv) {
        this.passwordEnv = passwordEnv;
    }

    public String getPasswordFile() {
        return passwordFile;
    }

    public void setPasswordFile(String passwordFile) {
        this.passwordFile = passwordFile;
    }

    public boolean isResetPassword() {
        return resetPassword;
    }

    public void setResetPassword(boolean resetPassword) {
        this.resetPassword = resetPassword;
    }

    public int getMinPasswordLength() {
        return minPasswordLength;
    }

    public void setMinPasswordLength(int minPasswordLength) {
        this.minPasswordLength = minPasswordLength;
    }
}
