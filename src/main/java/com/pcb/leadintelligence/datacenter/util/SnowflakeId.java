package com.pcb.leadintelligence.datacenter.util;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内自增 ID 生成器（演示用）。
 *
 * <p>真实部署应替换为雪花算法或数据库序列；本工程保持"代码简洁"，用
 * 时间戳 + 原子计数避免多线程重复，保证单进程内唯一。
 */
public final class SnowflakeId {

    private static final AtomicLong COUNTER = new AtomicLong(System.currentTimeMillis());

    private SnowflakeId() {
    }

    public static long next() {
        return COUNTER.incrementAndGet();
    }
}
