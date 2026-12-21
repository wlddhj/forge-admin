package com.forge.modules.ai.agent.bot;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.command.AgentOperationService.LocalCommand;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.dto.agent.BotReportDtos.Candidate;
import com.forge.modules.ai.dto.agent.BotReportDtos.Candidates;
import com.forge.modules.ai.entity.AiAgentOperation;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.entity.AiBotReport;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotReportMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.dto.user.UserSimpleResponse;
import com.forge.modules.system.service.SysUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 站内汇报只交付受控引用。审批、投递、打开分别按当前身份核对，禁止把负责人权限转交给接收人。 */
@Component
@RequiredArgsConstructor
public class BotReportDelivery implements LocalCommand {
    /** 审批运行的固定来源和节点标识。 */
    public static final String SOURCE = "bot.report";
    static final String RESOURCE = "bot-report";
    private static final String QUERY = "ai:bot:query";
    static final String APPROVE = "ai:bot:approve";
    static final String RECEIVE = "ai:bot:receive";
    static final int VERSION = 1;

    private final BotAccess access;
    private final AgentTaskActor actors;
    private final SysUserService users;
    private final TenantApi tenantApi;
    private final TenantProperties tenants;
    private final AiBotReportMapper reports;
    private final AiAgentOperationMapper operations;
    private final AiBotExecutionMapper executions;
    private final BotSchedule clock;

    /** 命令不复制草稿。事件编号、接收人、审核人和指纹一起冻结，执行时逐项比较。 */
    public record Command(long reportId, long executionId, long recipientId, long reviewerId, String hash) {
        static Command of(AiBotReport row) {
            return new Command(row.getId(), row.getExecutionId(), row.getRecipientId(), row.getReviewerId(), row.getDraftHash());
        }
    }

    @Override public String source() { return SOURCE; }

    private static boolean granted(String permission) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }

    private static void requireReport() {
        if (!granted("ai:bot:report")) throw new BusinessException(403, "岗位负责人缺少提交汇报权限");
    }

    /** 仅对本人的岗位开放。候选资格按当前模板声明的业务查询权筛选，最终保存、审批和投递仍按真实身份复核。 */
    public Candidates candidates(long id) {
        var bot = access.owned(id, false);
        var permission = access.report(bot.getTemplateCode()).report().permission();
        return access.asOperator(bot, false, () -> {
            requireReport();
            var reviewers = new ArrayList<Candidate>();
            var recipients = new ArrayList<Candidate>();
            for (var member : users.visibleMemberPermissions(Set.copyOf(List.of(QUERY, permission, APPROVE, RECEIVE)))) {
                var codes = member.permissions();
                if (!codes.contains(QUERY) || !codes.contains(permission)) continue;
                var candidate = new Candidate(member.id(), member.nickname());
                if (codes.contains(APPROVE) && !bot.getOwnerId().equals(member.id())) reviewers.add(candidate);
                if (codes.contains(RECEIVE)) recipients.add(candidate);
            }
            return new Candidates(reviewers, recipients);
        });
    }

    /** 接收和审批均不要求有调用模型的权限。仅在隔离上下文内恢复租户成员，不能借用平台跨租户身份。 */
    private void restore(long tenant, long user) {
        actors.restore(user, tenant);
        if (!Objects.equals(UserContext.getCurrentUserId(), user)
                || Boolean.TRUE.equals(tenants.getEnable()) && !Objects.equals(UserContext.get().getTenantId(), tenant)) {
            throw new BusinessException(403, "汇报仅限本租户成员");
        }
    }

    private static boolean readable(LocalBotTemplate<?> template) {
        return granted(template.report().permission()) && template.sourceTool().allowed();
    }

    /** 分页前按收件人最新权限限定模板，防止通过总数或事件类型探测其他业务的数据。 */
    List<String> inboxTemplates(long tenant, long user) {
        return ScheduleDispatcher.isolated(tenant, () -> {
            restore(tenant, user);
            if (!granted(QUERY) || !granted(RECEIVE)) throw new BusinessException(403, "缺少汇报接收权限");
            var codes = access.reportCodes().stream().filter(code -> readable(access.report(code))).toList();
            if (codes.isEmpty()) throw new BusinessException(403, "缺少汇报业务查询权限");
            return codes;
        });
    }

    private void participant(long tenant, long user, String permission, LocalBotTemplate<?> template, String role) {
        ScheduleDispatcher.isolated(tenant, () -> {
            restore(tenant, user);
            var missing = new ArrayList<String>();
            if (!granted(QUERY)) missing.add("BOT 巡检");
            if (!granted(permission)) missing.add(APPROVE.equals(permission) ? "审批汇报" : "接收汇报");
            // 仅驳回失效的待办可不读取正文。其他路径都检查本模板的业务查询权限。
            if (template != null && !readable(template)) missing.add(template.report().permissionLabel());
            if (!missing.isEmpty()) {
                // 仅在负责人保存或提审时说明哪个可见人选失权，不向审批人透露其他成员的权限。
                if (role == null) throw new BusinessException(403, "成员已不具备汇报所需权限");
                String name = Objects.toString(UserContext.get().getNickname(), "");
                throw new BusinessException(403, role + " " + name + "（#" + user + "）缺少 "
                        + String.join("、", missing) + "权限");
            }
            return null;
        });
    }

    /** 在负责人自己的最新数据范围内重选目标，再分别校验各自身份。禁止自审、接收人自行批准。 */
    void targets(AiBot bot, boolean scheduled, long reviewer, List<Long> recipients) {
        targets(bot, scheduled, reviewer, recipients, true);
    }

    private void targets(AiBot bot, boolean scheduled, long reviewer, List<Long> recipients, boolean explain) {
        var template = access.report(bot.getTemplateCode());
        if (bot.getOwnerId() == reviewer || recipients.contains(reviewer)
                || recipients.size() != new HashSet<>(recipients).size()) {
            throw new BusinessException("审批人须独立于负责人和接收人，常规与升级接收人不能相同");
        }
        access.asOperator(bot, scheduled, () -> {
            requireReport();
            var visible = users.getAllUsersSimple().stream().map(UserSimpleResponse::getId).collect(Collectors.toSet());
            if (!visible.contains(reviewer) || !visible.containsAll(recipients)) {
                throw new BusinessException(403, "所选成员不可用或不在当前数据范围内");
            }
            return null;
        });
        participant(bot.getTenantId(), reviewer, APPROVE, template, explain ? "审批人" : null);
        for (int i = 0; i < recipients.size(); i++) {
            String role = i > 0 ? "升级接收人" : scheduled ? "常规接收人" : "接收人";
            participant(bot.getTenantId(), recipients.get(i), RECEIVE, template, explain ? role : null);
        }
    }

    /** 只按事件中锁定的坐标读取已核验草稿，旧数据缺失或内容变化均不可继续。 */
    AiBotExecution execution(AiBot bot, long id, String hash) {
        var row = executions.selectOne(BotQueue.scope(bot).eq(AiBotExecution::getId, id));
        if (row == null || !ScheduleLifecycle.SUCCEEDED.equals(row.getState()) || row.getRunId() == null
                || row.getDraft() == null || row.getDraft().isBlank()
                || hash != null && !hash.equals(DigestUtil.sha256Hex(row.getDraft()))) {
            throw new BusinessException(404, "汇报来源不存在或已变化");
        }
        return row;
    }

    /** 自动提审在排队、审批与投递期间都必须保持同一启用版本。手动提审与周期启停独立。 */
    AiBotExecution verify(AiBot bot, AiBotReport row) {
        boolean scheduled = !ScheduleLifecycle.MANUAL.equals(row.getEventType());
        if (!Objects.equals(row.getOwnerId(), bot.getOwnerId()) || !Objects.equals(row.getBotId(), bot.getId())
                || !Objects.equals(row.getTenantId(), bot.getTenantId())
                || scheduled && (!BotQueue.ACTIVE.equals(bot.getState()) || !bot.getRevision().equals(row.getRevision()))) {
            throw new BusinessException(409, "原岗位或汇报规则已变化");
        }
        targets(bot, scheduled, row.getReviewerId(), List.of(row.getRecipientId()), false);
        return execution(bot, row.getExecutionId(), row.getDraftHash());
    }

    private AiBotReport frozen(AiAgentOperation op, Long reviewer) {
        if (!SOURCE.equals(op.getSource()) || !RESOURCE.equals(op.getResourceType())
                || !Integer.valueOf(VERSION).equals(op.getCommandVersion())
                || !Objects.equals(op.getTenantId(), TenantContextHolder.getTenantId()) && Boolean.TRUE.equals(tenants.getEnable())) {
            throw new BusinessException(409, "汇报命令版本或来源不匹配");
        }
        var row = reports.selectOne(new LambdaQueryWrapper<AiBotReport>().eq(AiBotReport::getTenantId, op.getTenantId())
                .eq(AiBotReport::getApprovalRunId, op.getRunId()).eq(AiBotReport::getBlocked, false));
        if (row == null || !row.getReviewerId().equals(reviewer) || !row.getOwnerId().equals(op.getRequesterId())
                || !row.getId().toString().equals(op.getResourceId()) || row.getDeliveredTime() != null
                || !Command.of(row).equals(AgentJson.readCommand(op.getCommandJson(), Command.class))
                || !access.reportSource(row).getTemplateCode().equals(op.getAgentCode())) {
            throw new BusinessException(409, "汇报与审批时的内容不一致");
        }
        return row;
    }

    /** 只有原候选人能办理。失效的来源仍可驳回，无须再读取正文或恢复负责人的权限。 */
    @Override
    public void checkDecision(AiAgentOperation operation, long actor, boolean approved) {
        var row = frozen(operation, actor);
        if (approved) verify(access.locked(row.getBotId(), row.getTenantId()), row);
        else participant(row.getTenantId(), actor, APPROVE, null, null);
    }

    /** READY 命令持锁时写入站内凭据。没有事务外网络发送，崩溃后凭据和命令只能一同存在或一起回滚。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public String execute(AiAgentOperation operation) {
        try {
            if (!"READY".equals(operation.getStatus())) throw new BusinessException(409, "汇报未经审批");
            var row = frozen(operation, operation.getApproverId());
            verify(access.locked(row.getBotId(), row.getTenantId()), row);
            int changed = reports.update(null, new LambdaUpdateWrapper<AiBotReport>()
                    .eq(AiBotReport::getId, row.getId()).eq(AiBotReport::getTenantId, row.getTenantId())
                    .eq(AiBotReport::getApprovalRunId, operation.getRunId()).eq(AiBotReport::getBlocked, false)
                    .isNull(AiBotReport::getDeliveredTime).set(AiBotReport::getDeliveredTime, clock.now()));
            if (changed != 1) throw new BusinessException(409, "汇报已处理");
            return "BOT 汇报已投递至指定成员的站内收件箱";
        } catch (BusinessException denied) {
            // 运行状态对审批人可见，禁止回显内部账号、原始数据或鉴权异常。
            throw new BusinessException(403, "岗位、汇报来源或成员授权发生变化，未投递");
        }
    }

    /** 仅让已投递的接收人或待审批的候选人查阅纯文本。审批人不会获得通用草稿权限。 */
    public String read(long id, boolean review) {
        long tenant = access.tenant();
        Long user = UserContext.getCurrentUserId();
        var filter = new LambdaQueryWrapper<AiBotReport>().eq(AiBotReport::getTenantId, tenant).eq(AiBotReport::getBlocked, false);
        if (review) filter.eq(AiBotReport::getApprovalRunId, id).eq(AiBotReport::getReviewerId, user)
                .isNull(AiBotReport::getDeliveredTime);
        else filter.eq(AiBotReport::getId, id).eq(AiBotReport::getRecipientId, user).isNotNull(AiBotReport::getDeliveredTime);
        var row = reports.selectOne(filter);
        if (row == null) throw new BusinessException(404, "汇报不存在");
        if (review) {
            var op = operations.selectById(id);
            if (op == null || !"WAITING".equals(op.getStatus())) throw new BusinessException(404, "待审批汇报不存在");
            frozen(op, user);
        }
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        // 已投递的汇报按接收人当前权限打开。待审内容还须满足这次投递的全部前提。
        var bot = access.reportSource(row);
        var template = access.report(bot.getTemplateCode());
        if (!review) participant(tenant, user, RECEIVE, template, null);
        // 预览和收件使用相同正文，由原模板处理固定标题，证据原文和指纹不变。
        var original = review ? verify(bot, row) : execution(bot, row.getExecutionId(), row.getDraftHash());
        return template.delivered(original.getDraft());
    }
}
