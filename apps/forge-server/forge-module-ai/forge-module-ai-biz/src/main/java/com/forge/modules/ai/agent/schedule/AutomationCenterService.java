package com.forge.modules.ai.agent.schedule;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.bot.BotService;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.dto.agent.AutomationCenter.Access;
import com.forge.modules.ai.dto.agent.AutomationCenter.Job;
import com.forge.modules.ai.dto.agent.AutomationCenter.Key;
import com.forge.modules.ai.dto.agent.AutomationCenter.Kind;
import com.forge.modules.ai.dto.agent.AutomationCenter.Page;
import com.forge.modules.ai.dto.agent.AutomationCenter.Query;
import com.forge.modules.ai.dto.agent.AutomationCenter.Row;
import com.forge.modules.ai.dto.agent.AutomationCenter.Settings;
import com.forge.modules.ai.dto.agent.BotDtos;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.mapper.AutomationCenterMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 聚合租户的定时任务与本人的巡检计划。只读入口不会登记触发器、领取执行或恢复用户身份。 */
@Service
@RequiredArgsConstructor
public class AutomationCenterService {
    private final AutomationCenterMapper mapper;
    private final JobAccess jobs;
    private final BotService bots;

    /** 来源权限取交集。即使是管理员也不能通过中心读取他人的岗位。 */
    private Access access() {
        boolean job = AssistantAccess.has("ai:agent:job:list", "ai:agent:query");
        boolean bot = AssistantAccess.has("ai:bot:query");
        if (!AssistantAccess.has("ai:automation:query") || (!job && !bot)) {
            throw new BusinessException(403, "无权查看自动化任务");
        }
        return new Access(jobs.reader(), job, bot);
    }

    /** 在同一数据库快照上计算分类数量、统一分页和当前页明细。按来源拆分编号，避免同号任务串读。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page page(Query query) {
        var scope = access();
        if (query.getKind() != null && !(query.getKind() == Kind.BOT ? scope.bots() : scope.jobs())) {
            throw new BusinessException(403, "无权查看该类自动化任务");
        }
        if (query.getKeyword() != null) query.setKeyword(query.getKeyword().strip());
        var counts = new EnumMap<Kind, Long>(Kind.class);
        for (var count : mapper.counts(scope, query)) counts.put(count.kind(), count.amount());
        long total = query.getKind() == null ? counts.values().stream().mapToLong(Long::longValue).sum()
                : counts.getOrDefault(query.getKind(), 0L);
        long offset = (query.getPageNum() - 1L) * query.getPageSize();
        if (offset >= total) return new Page(List.of(), total, counts);

        var keys = mapper.keys(scope, query, offset);
        var tasks = jobs.summaries(keys.stream().filter(k -> k.kind() != Kind.BOT).map(Key::id).toList())
                .stream().collect(Collectors.toMap(AiAgentJob::getId, Function.identity()));
        var patrols = bots.ownedJobs(keys.stream().filter(k -> k.kind() == Kind.BOT).map(Key::id).toList())
                .stream().collect(Collectors.toMap(BotDtos.Job::id, Function.identity()));
        var rows = keys.stream().map(key -> {
            if (key.kind() == Kind.BOT) return new Row(key.kind(), key.updatedAt(), null, patrols.get(key.id()));
            var job = tasks.get(key.id());
            return new Row(key.kind(), key.updatedAt(), new Job(job.getId(), job.getJobName(), job.getAgentCode(),
                    job.getTeamCode(), job.getCronExpression(), job.getStatus(), job.getLastRunId(), job.isLastRunReadable()), null);
        }).toList();
        return new Page(rows, total, counts);
    }

    /** 编辑时才复核配置权限并读取当前租户的原始指令。已删除和其他租户的任务均返回不存在。 */
    public Settings settings(long id) {
        if (!access().jobs() || !AssistantAccess.has("ai:agent:job:config")) {
            throw new BusinessException(403, "无权编辑定时任务");
        }
        var job = jobs.require(id, false);
        return new Settings(job.getId(), job.getJobName(), job.getAgentCode(), job.getTeamCode(),
                job.getCronExpression(), job.getStatus(), job.getInputTemplate());
    }
}
