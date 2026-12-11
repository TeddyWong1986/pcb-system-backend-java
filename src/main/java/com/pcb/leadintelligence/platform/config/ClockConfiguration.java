package com.pcb.leadintelligence.platform.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 单一时钟来源（J16）。
 *
 * <p>跟进任务的「今日/逾期」口径、夏令时边界、任务生成都依赖当前时间。把这些判断全部走注入的
 * {@link Clock}，测试里用固定时钟（{@code Clock.fixed}）就能把时区与 DST 边界钉死，
 * 不必等到真实凌晨去撞运气，也不会让「今天」在测试与生产间出现两种语义。
 */
@Configuration
public class ClockConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
