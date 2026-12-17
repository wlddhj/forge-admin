package com.forge.modules.ai.agent.evaluation;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.dto.agent.Evaluation.Pilot;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.service.AiTenantSkillBindingService;
import com.forge.modules.ai.service.EvaluationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;

/** 管理当前租户的试点和正式版。每个 Agent 同时只试点一项，每个因素独立维护正式版本。 */
@Service
@RequiredArgsConstructor
public class EvaluationRollouts {
    private final EvaluationStore store;
    private final EvaluationReports reports;
    private final EvaluationPlanner planner;
    private final AiEvaluationBatchMapper batches;
    private final AiAgentConfigMapper agents;
    private final AiTenantSkillBindingService bindings;
    private final AiSharedConfigAccess shared;
    private final ObjectMapper json;

    /** 动作由不同权限的服务端路由确定，旧试点的回退请求不能变成撤回正式版。 */
    public enum Action {
        START("NONE", "ACTIVE"), ROLLBACK("ACTIVE", "REVERTED"),
        RELEASE("ACTIVE", "RELEASED"), WITHDRAW("RELEASED", "REVERTED");

        private final String expected;
        private final String target;

        Action(String expected, String target) {
            this.expected = expected;
            this.target = target;
        }
    }

    /** 先核对租户，再按 Agent、批次的固定顺序锁定并重查，避免前后版本互相等待或使用排队前的快照。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void transition(long id, Pilot request, Action action) {
        var original = store.batch(id, false);
        if (!action.expected.equals(original.getPilotState())) {
            throw new BusinessException(409, "操作状态已变化，请刷新报告");
        }
        boolean skill = "SKILL".equals(original.getFactor());
        if (skill ? !EvaluationPlanner.canBind() : !EvaluationPlanner.has("ai:agent:config")) {
            throw new BusinessException(403, "缺少目标配置或技能绑定权限");
        }
        if (!skill) shared.requirePlatformWriter();
        var agent = agents.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getId, original.getAgentId()).last("FOR UPDATE"));
        var row = store.batch(id, true);
        var plan = json.readValue(row.getPlanJson(), Plan.class);
        if (!action.expected.equals(row.getPilotState()) || request.agentId() != row.getAgentId()
                || !request.fingerprint().equals(plan.fingerprint())) {
            throw new BusinessException(409, "试点状态、目标或版本已变化，请刷新报告");
        }
        if (agent == null && (action == Action.START || action == Action.RELEASE)) {
            throw new BusinessException("目标 Agent 不存在");
        }
        if ((action == Action.START || action == Action.WITHDRAW) && batches.exists(new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, row.getTenantId()).eq(AiEvaluationBatch::getActiveAgentId, row.getAgentId()))) {
            throw new BusinessException(409, "当前租户该 Agent 仍有试点，请先结束试点");
        }

        long user = UserContext.getCurrentUserId();
        var change = update(row, action.expected, user)
                .set(AiEvaluationBatch::getPilotState, action.target)
                .set(AiEvaluationBatch::getActiveAgentId, action == Action.START ? row.getAgentId() : null)
                .set(AiEvaluationBatch::getReleasedAgentId, action == Action.RELEASE ? row.getAgentId() : null);
        var now = LocalDateTime.now();
        String note = request.note().trim();
        switch (action) {
            case START -> {
                var blockers = reports.report(id).blockers();
                if (!blockers.isEmpty()) throw new BusinessException(409, blockers.getFirst());
                planner.prepare(plan.start(), store.dataset(row.getSetId()), plan);
                if (skill) bindings.update(0, row.getAgentId(),
                        new SkillDtos.Selection(plan.inherited(), plan.previous(), false, plan.candidate().skills()));
                change.set(AiEvaluationBatch::getPublishBy, user).set(AiEvaluationBatch::getPublishNote, note)
                        .set(AiEvaluationBatch::getPublishTime, now);
            }
            case RELEASE -> {
                if (skill) bindings.requireExplicit(row.getAgentId(), plan.candidate().skills());
                approve(row, plan, change, user);
                change.set(AiEvaluationBatch::getReleaseBy, user).set(AiEvaluationBatch::getReleaseNote, note)
                        .set(AiEvaluationBatch::getReleaseTime, now);
            }
            case ROLLBACK, WITHDRAW -> {
                // 退出不依赖候选模型仍可用。显式技能必须与原试点一致，避免覆盖后来的手工调整。
                if (skill) bindings.update(0, row.getAgentId(),
                        new SkillDtos.Selection(false, plan.candidate().skills(), plan.inherited(), plan.previous()));
                if (action == Action.ROLLBACK) {
                    change.set(AiEvaluationBatch::getPilotMetrics, json.writeValueAsString(reports.liveStats(row, plan)));
                }
                change.set(AiEvaluationBatch::getRollbackBy, user).set(AiEvaluationBatch::getRollbackNote, note)
                        .set(AiEvaluationBatch::getRollbackTime, now);
            }
        }
        try {
            save(change);
            // 必须先释放当前版本的唯一键，再恢复上一版。任一条件更新失败则整个事务回滚。
            if (action == Action.WITHDRAW && row.getPreviousReleaseId() != null) {
                var previous = store.batch(row.getPreviousReleaseId(), true);
                if (!previous.getAgentId().equals(row.getAgentId()) || !previous.getFactor().equals(row.getFactor())) {
                    throw new BusinessException(409, "上一版发布记录不匹配");
                }
                save(update(previous, "SUPERSEDED", user).set(AiEvaluationBatch::getPilotState, "RELEASED")
                        .set(AiEvaluationBatch::getReleasedAgentId, row.getAgentId()));
            }
        } catch (DuplicateKeyException conflict) {
            throw new BusinessException(409, "当前租户的试点或正式版已变化，请刷新报告");
        }
    }

    /** 保存决定时的真实效果。指导试点是在现行指导上追加，转正式时只持久化租户追加部分。 */
    private void approve(AiEvaluationBatch row, Plan plan, LambdaUpdateWrapper<AiEvaluationBatch> change, long user) {
        // 仅采用锁内新计算的统计和生效配置指纹，前端不能提交放行结论。
        var report = reports.report(row.getId());
        var evidence = report.rollout();
        if (!evidence.releaseBlockers().isEmpty()) throw new BusinessException(409, evidence.releaseBlockers().getFirst());
        var dataset = store.dataset(row.getSetId());
        if (!DigestUtil.sha256Hex(dataset.getContent()).equals(plan.setHash())) {
            throw new BusinessException(409, "样本版本已变化，请重新评测");
        }
        change.set(AiEvaluationBatch::getPilotMetrics, json.writeValueAsString(evidence.stats()));
        var previous = batches.selectOne(new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, row.getTenantId())
                .eq(AiEvaluationBatch::getReleasedAgentId, row.getAgentId())
                .eq(AiEvaluationBatch::getFactor, row.getFactor()).last("FOR UPDATE"));
        if (previous != null) {
            save(update(previous, "RELEASED", user).set(AiEvaluationBatch::getReleasedAgentId, null)
                    .set(AiEvaluationBatch::getPilotState, "SUPERSEDED"));
            change.set(AiEvaluationBatch::getPreviousReleaseId, previous.getId());
        }
        if ("CONFIG".equals(row.getFactor())) {
            String guidance = plan.start().choice().guidance();
            if (previous != null && plan.revision().equals(json.readValue(previous.getPlanJson(), Plan.class).revision())) {
                guidance = EvaluationOverlay.append(previous.getReleaseGuidance(), guidance);
            }
            change.set(AiEvaluationBatch::getReleaseGuidance, guidance);
        }
    }

    private LambdaUpdateWrapper<AiEvaluationBatch> update(AiEvaluationBatch row, String expected, long user) {
        return new LambdaUpdateWrapper<AiEvaluationBatch>().eq(AiEvaluationBatch::getTenantId, row.getTenantId())
                .eq(AiEvaluationBatch::getId, row.getId()).eq(AiEvaluationBatch::getPilotState, expected)
                .set(AiEvaluationBatch::getUpdateBy, user);
    }

    private void save(LambdaUpdateWrapper<AiEvaluationBatch> change) {
        if (batches.update(change) != 1) throw new BusinessException(409, "发布状态已变化，请刷新报告");
    }
}
