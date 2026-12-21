package com.forge.modules.ai.agent.bot;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.schedule.ScheduleSource;
import com.forge.modules.ai.dto.agent.BotReportDtos.Rule;
import com.forge.modules.ai.dto.agent.BotReportDtos.Submit;
import com.forge.modules.ai.dto.agent.BotReportDtos.Summary;
import com.forge.modules.ai.entity.AiAgentOperation;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.entity.AiBotReport;
import com.forge.modules.ai.entity.AiBotReportRule;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.ai.mapper.AiBotReportMapper;
import com.forge.modules.ai.mapper.AiBotReportRuleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 巡检完成时登记事件。统一调度器只负责提审，投递由人工待办批准后的持久化命令负责。 */
@Service
@RequiredArgsConstructor
public class BotReportService implements ScheduleSource {
    private static final String ESCALATED = "ESCALATED";
    private final BotAccess access;
    private final BotReportDelivery delivery;
    private final BotSchedule clock;
    private final AiBotMapper bots;
    private final AiBotExecutionMapper executions;
    private final AiBotReportRuleMapper rules;
    private final AiBotReportMapper reports;
    private final AiAgentRunMapper runs;
    private final AgentOperationService commands;

    private AiBotReportRule lookup(AiBot bot) {
        return rules.selectOne(new LambdaQueryWrapper<AiBotReportRule>().eq(AiBotReportRule::getBotId, bot.getId())
                .eq(AiBotReportRule::getTenantId, bot.getTenantId()));
    }

    /** 从未配置的旧岗位保持关闭，不扫描或推送历史草稿。 */
    @Transactional(readOnly = true)
    public Rule rule(long id) {
        var bot = access.owned(id, false);
        access.report(bot.getTemplateCode());
        var rule = lookup(bot);
        if (rule == null || !rule.getEnabled()) return new Rule(bot.getRevision(), false, null, null, null, null);
        return new Rule(bot.getRevision(), true, rule.getReviewerId(), rule.getRecipientId(),
                rule.getThreshold(), rule.getEscalationId());
    }

    /** 与岗位编辑使用同一把锁和版本。关闭时不依赖旧人选仍有效，并彻底清空原配置。 */
    @Transactional(rollbackFor = Exception.class)
    public void configure(long id, Rule input) {
        var bot = access.owned(id, true);
        var report = access.report(bot.getTemplateCode()).report();
        BotQueue.version(bot, input.revision());
        if (!BotQueue.PAUSED.equals(bot.getState()) || executions.exists(BotQueue.scope(bot)
                .in(AiBotExecution::getState, ScheduleLifecycle.QUEUED, ScheduleLifecycle.RUNNING))) {
            throw new BusinessException(409, "请先暂停岗位并等待巡检结束");
        }
        var rule = new AiBotReportRule();
        rule.setBotId(id);
        rule.setTenantId(bot.getTenantId());
        rule.setEnabled(input.enabled());
        if (input.enabled()) {
            if (input.threshold() != null && report.metricLabel() == null) {
                throw new BusinessException(400, "当前岗位未声明升级指标");
            }
            if (input.reviewerId() == null || input.recipientId() == null
                    || (input.threshold() == null) != (input.escalationId() == null)) {
                throw new BusinessException("请指定审批人和接收人，升级阈值和升级接收人须同时填写");
            }
            delivery.targets(bot, true, input.reviewerId(), input.escalationId() == null
                    ? List.of(input.recipientId()) : List.of(input.recipientId(), input.escalationId()));
            rule.setReviewerId(input.reviewerId());
            rule.setRecipientId(input.recipientId());
            rule.setThreshold(input.threshold());
            rule.setEscalationId(input.escalationId());
        }
        if (lookup(bot) == null) {
            rules.insert(rule);
        } else if (rules.update(null, new LambdaUpdateWrapper<AiBotReportRule>()
                .eq(AiBotReportRule::getBotId, id).eq(AiBotReportRule::getTenantId, bot.getTenantId())
                .set(AiBotReportRule::getEnabled, rule.getEnabled()).set(AiBotReportRule::getReviewerId, rule.getReviewerId())
                .set(AiBotReportRule::getRecipientId, rule.getRecipientId()).set(AiBotReportRule::getThreshold, rule.getThreshold())
                .set(AiBotReportRule::getEscalationId, rule.getEscalationId())) != 1) {
            throw new BusinessException(409, "汇报规则已更新");
        }
        if (bots.update(null, new LambdaUpdateWrapper<AiBot>().eq(AiBot::getId, id)
                .eq(AiBot::getTenantId, bot.getTenantId()).eq(AiBot::getRevision, bot.getRevision())
                .set(AiBot::getRevision, bot.getRevision() + 1)) != 1) {
            throw new BusinessException(409, "岗位已更新，请刷新");
        }
    }

    /** 仅接收持有岗位锁的成功周期事件。阈值只使用模板提供的已核验业务指标，升级替代常规投递。 */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void completed(AiBot bot, AiBotExecution row, Long metric) {
        if (!ScheduleLifecycle.SCHEDULE.equals(row.getTriggerType()) || !ScheduleLifecycle.SUCCEEDED.equals(row.getState())
                || !BotQueue.ACTIVE.equals(bot.getState()) || !Objects.equals(row.getRevision(), bot.getRevision())) return;
        var executor = access.executor(bot.getTemplateCode());
        if (executor == null || !executor.capabilities().reportable()) return;
        var rule = lookup(bot);
        if (rule == null || !rule.getEnabled()) return;
        boolean escalate = rule.getThreshold() != null && metric != null && metric >= rule.getThreshold();
        Long recipient = escalate ? rule.getEscalationId() : rule.getRecipientId();
        if (existing(bot, row.getId(), recipient) != null) return;
        // 来源没有提供有效指标时，不能静默降级为普通目标。
        var event = event(bot, row, escalate ? ESCALATED : ScheduleLifecycle.SCHEDULE, rule.getReviewerId(), recipient);
        event.setBlocked(rule.getThreshold() != null && metric == null);
        reports.insert(event);
    }

    private AiBotReport existing(AiBot bot, long execution, long recipient) {
        return reports.selectOne(new LambdaQueryWrapper<AiBotReport>().eq(AiBotReport::getTenantId, bot.getTenantId())
                .eq(AiBotReport::getOwnerId, bot.getOwnerId()).eq(AiBotReport::getBotId, bot.getId())
                .eq(AiBotReport::getExecutionId, execution).eq(AiBotReport::getRecipientId, recipient));
    }

    private AiBotReport event(AiBot bot, AiBotExecution row, String type, Long reviewer, Long recipient) {
        var report = new AiBotReport();
        report.setTenantId(bot.getTenantId());
        report.setBotId(bot.getId());
        report.setExecutionId(row.getId());
        report.setRevision(bot.getRevision());
        report.setEventType(type);
        report.setOwnerId(bot.getOwnerId());
        report.setReviewerId(reviewer);
        report.setRecipientId(recipient);
        report.setDraftHash(DigestUtil.sha256Hex(row.getDraft()));
        report.setBlocked(false);
        return report;
    }

    /** 手动从已有草稿提审，不重新调用 Agent。同事件同接收人返回原编号，禁止更换审批人绕过驳回。 */
    @Transactional(rollbackFor = Exception.class)
    public long submit(long id, long execution, Submit input) {
        var bot = access.owned(id, true);
        access.report(bot.getTemplateCode());
        var previous = existing(bot, execution, input.recipientId());
        if (previous != null) {
            if (!previous.getReviewerId().equals(input.reviewerId())) throw new BusinessException(409, "此接收人已提审，不能更换审批人");
            return previous.getId();
        }
        var row = delivery.execution(bot, execution, null);
        delivery.targets(bot, false, input.reviewerId(), List.of(input.recipientId()));
        var report = event(bot, row, ScheduleLifecycle.MANUAL, input.reviewerId(), input.recipientId());
        reports.insert(report);
        request(bot, report, source(row));
        return report.getId();
    }

    @Override
    public List<Route> pending() {
        return reports.pending().stream().map(row -> new Route(row.getTenantId(), row.getBotId(), row.getId())).toList();
    }

    /** 事件和审批单之间即使重启也能接续。只在首次写入待办前处理明确的拒绝，数据库异常保持可恢复。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void process(Route route) {
        var bot = access.locked(route.targetId(), route.tenantId());
        var row = reports.selectOne(new LambdaQueryWrapper<AiBotReport>()
                .eq(AiBotReport::getTenantId, route.tenantId()).eq(AiBotReport::getBotId, route.targetId())
                .eq(AiBotReport::getId, route.executionId()).eq(AiBotReport::getBlocked, false)
                .isNull(AiBotReport::getApprovalRunId).isNull(AiBotReport::getDeliveredTime).last("FOR UPDATE"));
        if (row == null) return;
        AiAgentRun original;
        try {
            original = source(delivery.verify(bot, row));
        } catch (BusinessException invalid) {
            mark(row, null);
            return;
        }
        request(bot, row, original);
    }

    private AiAgentRun source(AiBotExecution execution) {
        var original = runs.selectOne(new LambdaQueryWrapper<AiAgentRun>().eq(AiAgentRun::getId, execution.getRunId())
                .eq(AiAgentRun::getTenantId, execution.getTenantId()).eq(AiAgentRun::getUserId, execution.getOwnerId())
                .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_SUCCEEDED).eq(AiAgentRun::getTriggerType, "BUSINESS"));
        if (original == null) throw new BusinessException(409, "原巡检运行不可用");
        return original;
    }

    /** 原巡检保持成功。另建不含正文的审批运行，复用原技能快照、人工待办和持久化写命令队列。 */
    private void request(AiBot bot, AiBotReport report, AiAgentRun original) {
        var run = new AiAgentRun();
        run.setTenantId(report.getTenantId());
        run.setUserId(report.getOwnerId());
        run.setAgentId(original.getAgentId());
        run.setExecutionProfile(original.getExecutionProfile());
        run.setInputSummary("BOT 汇报 · 巡检 #" + report.getExecutionId());
        run.setTriggerType("BUSINESS");
        run.setLastNode(BotReportDelivery.SOURCE);
        run.setStartTime(clock.now());
        run.setStatus(AiAgentRun.STATUS_RUNNING);
        runs.insert(run);
        var op = new AiAgentOperation();
        op.setTenantId(report.getTenantId());
        op.setRunId(run.getId());
        op.setRequesterId(report.getOwnerId());
        op.setSource(BotReportDelivery.SOURCE);
        op.setResourceType(BotReportDelivery.RESOURCE);
        op.setResourceId(report.getId().toString());
        op.setAgentCode(bot.getTemplateCode());
        op.setCommandVersion(BotReportDelivery.VERSION);
        op.setCommandJson(AgentJson.write(BotReportDelivery.Command.of(report)));
        op.setStatus("WAITING");
        String title = ESCALATED.equals(report.getEventType()) ? "BOT 指标升级汇报" : "BOT 汇报审批";
        String detail = "负责人 #" + report.getOwnerId() + " 申请将巡检 #" + report.getExecutionId()
                + " 的汇报投递至用户 #" + report.getRecipientId() + " 的站内收件箱。";
        commands.createPending(run, op, title, detail, Set.of(report.getReviewerId()));
        mark(report, run.getId());
    }

    // 关联待办或在失权时终止事件，不允许覆盖其他节点已经提交的结论。
    private void mark(AiBotReport report, Long runId) {
        int count = reports.update(null, new LambdaUpdateWrapper<AiBotReport>().eq(AiBotReport::getId, report.getId())
                .eq(AiBotReport::getTenantId, report.getTenantId()).eq(AiBotReport::getBlocked, false)
                .isNull(AiBotReport::getApprovalRunId).set(AiBotReport::getApprovalRunId, runId)
                .set(AiBotReport::getBlocked, runId == null));
        if (count != 1) throw new BusinessException(409, "汇报事件已处理");
    }

    /** 收件箱按本人和实际送达时间过滤，先检查业务查询权，避免通过列表探测升级信息。 */
    public PageResult<Summary> page(boolean inbox, long page, long size) {
        long tenant = access.tenant();
        long user = UserContext.getCurrentUserId();
        var codes = inbox ? delivery.inboxTemplates(tenant, user) : List.<String>of();
        var result = reports.page(new Page<>(page, size), tenant, user, inbox, codes);
        return PageResult.of(result.getRecords(), result.getTotal(), page, size);
    }
}
