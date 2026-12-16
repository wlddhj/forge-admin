package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.entity.AiBot;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/** 使用固定业务时区计算窗口和日额度，不依赖部署节点或浏览器时区。 */
@Component
public class BotSchedule {
    /** 存储精度与 MySQL datetime 一致。 */
    public LocalDateTime now() {
        return ScheduleClock.at(Instant.now());
    }

    /** 接口已约束时间格式。空区间表示关闭，禁止只填一端或用相等端点表达全天。 */
    public void validate(Settings request) {
        if ((request.quietStart() == null) != (request.quietEnd() == null)
                || request.quietStart() != null && request.quietStart().equals(request.quietEnd())) {
            throw new BusinessException("请同时设置两个不同的静默时间，或同时清空");
        }
    }

    /** 启用时定位到未来第一个指定时刻，过去的窗口不补跑。 */
    public LocalDateTime first(AiBot bot, LocalDateTime now) {
        var first = now.toLocalDate().atTime(LocalTime.parse(bot.getFirstTime()));
        return first.isAfter(now) ? first : first.plusDays(1);
    }

    /** 调度器中断后仅处理最近一次到期窗口，周期锚点不会随执行耗时漂移。 */
    public LocalDateTime latest(AiBot bot, LocalDateTime now) {
        var due = bot.getNextFireTime();
        long hours = ChronoUnit.HOURS.between(due, now);
        return due.plusHours(hours / bot.getIntervalHours() * bot.getIntervalHours());
    }

    /** 左闭右开，跨午夜时拆成当天晚间和次日清晨。 */
    public boolean quiet(AiBot bot, LocalDateTime at) {
        if (bot.getQuietStart() == null) return false;
        var start = LocalTime.parse(bot.getQuietStart());
        var end = LocalTime.parse(bot.getQuietEnd());
        var time = at.toLocalTime();
        return start.isBefore(end) ? !time.isBefore(start) && time.isBefore(end)
                : !time.isBefore(start) || time.isBefore(end);
    }
}
