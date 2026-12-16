package com.forge.modules.ai.agent.schedule;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 执行窗口统一按上海时间入库，保持数据库秒精度，Quartz 本身的 Cron 时区不变。 */
@Component
public class ScheduleClock {
    /** 当前时刻，便于业务时钟和测试使用同一精度。 */
    public LocalDateTime now() { return at(Instant.now()); }

    /** 将调度源提供的准确触发时刻转为流水时间。 */
    public static LocalDateTime at(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.of("Asia/Shanghai")).withNano(0);
    }
}
