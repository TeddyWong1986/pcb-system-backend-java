package com.pcb.leadintelligence.platform.messaging.outbox;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

/**
 * 当前进程的 Worker 标识（J09）。
 *
 * <p>租约的 owner 必须<b>每个进程不同</b>：同主机起两个 Worker 实例时用主机名会让两者的租约互相覆盖，
 * 「抢占」退化成「谁最后写谁赢」。因此主机名 + 进程 PID + 随机后缀三者组合，重启后也必然是新身份。
 */
@Component
public class WorkerIdentity {

    private final String id;

    public WorkerIdentity() {
        this.id = build();
    }

    public String id() {
        return id;
    }

    private static String build() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException unknown) {
            host = "unknown-host";
        }
        long pid = ProcessHandle.current().pid();
        return host + "-" + pid + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
