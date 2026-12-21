package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Job;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Template;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 本人名下的岗位和汇报管理。列表不返回草稿、工具参数或后台身份。 */
@Service
@RequiredArgsConstructor
public class BotService {
    private final BotAccess access;
    private final BotSchedule clock;
    private final BotQueue queue;
    private final AiBotMapper bots;
    private final AiBotExecutionMapper records;

    /** 按当前租户和用户分页，批量汇总当日额度。停用模板仍保留岗位和历史追溯。 */
    public PageResult<Job> list(String keyword, String state, long page, long size) {
        var tenant = access.tenant();
        var owner = UserContext.getCurrentUserId();
        var result = bots.selectPage(new Page<>(page, size), new LambdaQueryWrapper<AiBot>()
                .eq(AiBot::getTenantId, tenant).eq(AiBot::getOwnerId, owner)
                .like(!keyword.isBlank(), AiBot::getBotName, keyword.strip())
                .eq(!state.isBlank(), AiBot::getState, state).orderByDesc(AiBot::getId));
        return PageResult.of(present(result.getRecords(), tenant, owner), result.getTotal(), page, size);
    }

    /** 只补齐自动化中心当前页的本人岗位，复查归属并沿用原列表的模板资格与当日额度。 */
    public List<Job> ownedJobs(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        var tenant = access.tenant();
        var owner = UserContext.getCurrentUserId();
        var rows = bots.selectList(new LambdaQueryWrapper<AiBot>().eq(AiBot::getTenantId, tenant)
                .eq(AiBot::getOwnerId, owner).in(AiBot::getId, ids));
        return present(rows, tenant, owner);
    }

    private List<Job> present(List<AiBot> rows, long tenant, long owner) {
        var ids = rows.stream().map(AiBot::getId).toList();
        var used = new HashMap<Long, Integer>();
        if (!ids.isEmpty()) {
            records.usage(tenant, owner, ids, clock.now().toLocalDate())
                    .forEach(row -> used.put(row.botId(), row.occupied()));
        }
        var templates = access.templates().stream().collect(Collectors.toMap(Template::code, t -> t));
        String nickname = UserContext.get().getNickname();
        String user = nickname == null || nickname.isBlank() ? UserContext.getCurrentUsername() : nickname;
        return rows.stream().map(b -> {
            var template = templates.get(b.getTemplateCode());
            return new Job(b.getId(), b.getBotName(), b.getTemplateCode(),
                    template == null ? "模板不可用" : template.name(), user, b.getState(), b.getFirstTime(),
                    b.getIntervalHours(), b.getQuietStart(), b.getQuietEnd(), b.getDailyLimit(), used.getOrDefault(b.getId(), 0),
                    b.getNextFireTime(), b.getRevision(), b.getIdentityId(), b.getIdentityRevision(),
                    template == null ? null : template.capabilities());
        }).toList();
    }

    /** 新建默认暂停，负责人固定为当前用户。修改前必须暂停周期并等待手动尝试结束。 */
    @Transactional(rollbackFor = Exception.class)
    public long save(Long id, Settings request) {
        clock.validate(request);
        if (id == null) {
            if (request.revision() != 0) throw new BusinessException(409, "新建岗位版本必须为 0");
            var bot = new AiBot();
            bot.setTenantId(access.tenant());
            bot.setOwnerId(UserContext.getCurrentUserId());
            access.configure(request);
            bot.setTemplateCode(request.templateCode());
            bot.setIdentityId(request.identityId());
            bot.setIdentityRevision(request.identityRevision());
            bot.setBotName(request.botName().strip());
            bot.setState(BotQueue.PAUSED);
            bot.setRevision(1);
            bot.setFirstTime(request.firstTime());
            bot.setIntervalHours(request.intervalHours());
            bot.setQuietStart(request.quietStart());
            bot.setQuietEnd(request.quietEnd());
            bot.setDailyLimit(request.dailyLimit());
            bots.insert(bot);
            return bot.getId();
        }
        var bot = access.owned(id, true);
        BotQueue.version(bot, request.revision());
        if (!Objects.equals(request.templateCode(), bot.getTemplateCode())) throw new BusinessException("岗位不能更换模板");
        if (!BotQueue.PAUSED.equals(bot.getState()) || queue.active(bot) != null) {
            throw new BusinessException(409, "请先暂停岗位并结束当前巡检");
        }
        access.configure(request);
        if (bots.update(null, new LambdaUpdateWrapper<AiBot>().eq(AiBot::getId, id)
                .eq(AiBot::getTenantId, bot.getTenantId()).eq(AiBot::getOwnerId, bot.getOwnerId())
                .eq(AiBot::getRevision, request.revision()).set(AiBot::getBotName, request.botName().strip())
                .set(AiBot::getIdentityId, request.identityId()).set(AiBot::getIdentityRevision, request.identityRevision())
                .set(AiBot::getFirstTime, request.firstTime()).set(AiBot::getIntervalHours, request.intervalHours())
                .set(AiBot::getQuietStart, request.quietStart()).set(AiBot::getQuietEnd, request.quietEnd())
                .set(AiBot::getDailyLimit, request.dailyLimit()).set(AiBot::getRevision, request.revision() + 1)) != 1) {
            throw new BusinessException(409, "岗位已更新，请刷新");
        }
        return id;
    }

    /** 历史按新到旧排序，列表在 SQL 层排除草稿。 */
    public PageResult<Execution> history(long id, long page, long size) {
        var bot = access.owned(id, false);
        var result = records.history(new Page<>(page, size), bot.getTenantId(), bot.getOwnerId(), bot.getId());
        return PageResult.of(result.getRecords(), result.getTotal(), page, size);
    }

    /** 查阅时重验原岗位的工具、Agent 和用户权限，不通过通用运行历史返回业务数据。 */
    public String draft(long id, long executionId) {
        var bot = access.owned(id, false);
        return access.asOperator(bot, false, () -> {
            var row = queue.get(bot, executionId);
            BotQueue.requireBinding(bot, row);
            if (!ScheduleLifecycle.SUCCEEDED.equals(row.getState()) || row.getDraft() == null) {
                throw new BusinessException(404, "草稿不存在");
            }
            return row.getDraft();
        });
    }
}
