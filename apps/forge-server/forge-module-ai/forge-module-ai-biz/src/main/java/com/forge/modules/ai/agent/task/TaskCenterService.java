package com.forge.modules.ai.agent.task;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import com.forge.modules.ai.dto.agent.TaskCenter.Access;
import com.forge.modules.ai.dto.agent.TaskCenter.Page;
import com.forge.modules.ai.dto.agent.TaskCenter.Query;
import com.forge.modules.ai.dto.agent.TaskCenter.Row;
import com.forge.modules.ai.dto.agent.TaskCenter.Source;
import com.forge.modules.ai.mapper.TaskCenterMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 按当前身份聚合摘要，不能凭任务中心权限扩大业务、运行、草稿和待办的可见范围。 */
@Service
@RequiredArgsConstructor
public class TaskCenterService {
    private final JobAccess jobs;
    private final TaskCenterMapper mapper;
    private final List<AgentTaskDefinition<?, ?, ?>> definitions;
    private final BotAccess bots;

    /** 同一只读事务内完成授权、计数和分页，避免审批恢复时列表与角标来自不同快照。 */
    @Transactional(readOnly = true)
    public Page page(Query query) {
        if (query.getStartDate() != null && query.getEndDate() != null && query.getStartDate().isAfter(query.getEndDate())) {
            throw new BusinessException(400, "开始日期不能晚于结束日期");
        }
        var access = access(query, null);
        var counts = mapper.counts(access, query);
        long total = counts.total(query.getView());
        long offset = (query.getPageNum() - 1L) * query.getPageSize();
        return new Page(offset >= total ? List.of() : mapper.rows(access, query, offset).stream()
                .map(this::present).toList(), counts, total);
    }

    /** 只按服务端已注册的定义识别业务任务，不根据前端路由推断。 */
    boolean isBusinessTask(String type) {
        return definitions.stream().anyMatch(definition -> definition.code().equals(type) && definition.businessEntry());
    }

    /** 只访问已经注册的静态能力，不逐行读取业务数据或恢复负责人。 */
    Row present(Row row) {
        return "BOT".equals(row.source()) ? row.withCapabilities(bots.capabilities(row.taskType())) : row;
    }

    /** 详情和推送逐次复用列表的授权规则，只核对目标记录的业务范围。 */
    Access access(Query query, Long id) {
        var reader = jobs.reader();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw new BusinessException(403, "请先登录");
        var codes = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        if (!codes.contains("ai:task-center:query")) throw new BusinessException(403, "无权访问任务中心");
        return new Access(reader, codes.contains("ai:agent:query"), codes.contains("ai:bot:query"),
                codes.contains("ai:agent:approve") || codes.contains("ai:agent:reject"),
                codes.contains("ai:bot:query") && codes.contains("ai:bot:approve"),
                codes, visibleScopes(reader, query, codes, id));
    }

    /** 恢复原任务定义的权限和对象校验。未知类型、已删除资源及损坏的范围都不参与计数。 */
    private Map<String, Set<String>> visibleScopes(Reader reader, Query query, Set<String> codes, Long id) {
        if ((query.getSource() != null && query.getSource() != Source.TASK) || definitions.isEmpty()) return Map.of();
        var candidates = mapper.scopes(reader, query, id);
        var valid = new HashMap<String, Set<String>>();
        for (var definition : definitions) {
            var group = new HashSet<String>();
            for (var item : candidates) {
                if (!definition.code().equals(item.taskType())) continue;
                try {
                    if (codes.containsAll(definition.permissions(item.scopeKey()))) group.add(item.scopeKey());
                } catch (BusinessException | NumberFormatException malformed) {
                    // 旧范围格式错误，不得跳过业务校验展示摘要。
                }
            }
            if (group.isEmpty()) continue;
            group.retainAll(definition.visibleScopes(Set.copyOf(group)));
            if (!group.isEmpty()) valid.put(definition.code(), group);
        }
        return valid;
    }
}
