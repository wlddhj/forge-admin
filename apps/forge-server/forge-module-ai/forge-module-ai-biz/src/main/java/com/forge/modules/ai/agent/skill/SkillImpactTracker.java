package com.forge.modules.ai.agent.skill;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentApprovalResume;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentOperation;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;

/** 仅由平台技能服务完成鉴权并校验版本后调用。影响范围以运行快照为准，不能依赖可能已变更的 Agent 配置。 */
@Component
@RequiredArgsConstructor
public class SkillImpactTracker {
    private final AiAgentConfigMapper configs;
    private final AiAgentRunMapper runs;
    private final AiAgentTodoMapper todos;
    private final AiAgentOperationMapper operations;
    private final AiAgentApprovalResumeMapper resumes;
    private final ObjectMapper json;

    /** 提供最小范围的影响预览，不向前端暴露租户、业务输入或模型输出。 */
    public SkillDtos.Impact preview(String ref) {
        return scope(ref, affected(ref));
    }

    /** 在撤回事务内确认影响范围。普通停用保留在途审批，紧急撤回按实际租户逐一终止。 */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void confirm(String ref, String hash, boolean withdraw) {
        var active = affected(ref);
        if (!scope(ref, active).hash().equals(hash)) {
            throw new BusinessException(409, "引用或在途运行已变化，请重新查看影响范围");
        }
        if (!withdraw) return;
        for (var run : active) {
            if (run.getTenantId() == null) throw new BusinessException("运行缺少租户标识，已中止撤回");
            AgentApprovalQueue.withTenant(run.getTenantId(), () -> {
                cancel(run.getId(), run.getStatus());
                return null;
            });
        }
    }

    private List<AiAgentRun> affected(String ref) {
        return runs.findSkillRuns(ref).stream().filter(run -> {
            for (var entry : json.readTree(run.getExecutionProfile()).path("skills")) {
                if (ref.equals(entry.path("ref").asText())) return true;
            }
            return false;
        }).toList();
    }

    private SkillDtos.Impact scope(String ref, List<AiAgentRun> active) {
        var bindings = configs.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                        .select(AiAgentConfig::getId, AiAgentConfig::getAgentCode, AiAgentConfig::getAgentName,
                                AiAgentConfig::getSkillBindings)
                        .isNotNull(AiAgentConfig::getSkillBindings).orderByAsc(AiAgentConfig::getId))
                .stream().filter(config -> config.getSkillBindings() != null && config.getSkillBindings().contains(ref))
                .map(config -> new SkillDtos.Binding(config.getId(), config.getAgentCode(), config.getAgentName())).toList();
        var items = active.stream().map(run -> new SkillDtos.InFlight(run.getId(), run.getStatus())).toList();
        String hash = DigestUtil.sha256Hex(json.writeValueAsString(List.of(ref, bindings, items)));
        return new SkillDtos.Impact(bindings, items, hash);
    }

    private void cancel(Long id, String expectedStatus) {
        String message = "已紧急撤回关联技能，运行终止";
        // 和审批处理共用待办、命令以及恢复租约的条件更新，已完成的业务副作用不在此处逆转。
        todos.update(null, new LambdaUpdateWrapper<AiAgentTodo>()
                .eq(AiAgentTodo::getRunId, id).eq(AiAgentTodo::getStatus, AiAgentTodo.STATUS_PENDING)
                .set(AiAgentTodo::getStatus, AiAgentTodo.STATUS_REJECTED)
                .set(AiAgentTodo::getHandleComment, message).set(AiAgentTodo::getHandleTime, LocalDateTime.now()));
        operations.update(null, new LambdaUpdateWrapper<AiAgentOperation>()
                .eq(AiAgentOperation::getRunId, id).in(AiAgentOperation::getStatus, "WAITING", "READY")
                .set(AiAgentOperation::getStatus, "REJECTED"));
        resumes.delete(new LambdaQueryWrapper<AiAgentApprovalResume>().eq(AiAgentApprovalResume::getRunId, id));
        int changed = runs.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, id).eq(AiAgentRun::getStatus, expectedStatus)
                .set(AiAgentRun::getStatus, AiAgentRun.STATUS_CANCELLED).set(AiAgentRun::getErrorMsg, message)
                .set(AiAgentRun::getEndTime, LocalDateTime.now()));
        if (changed != 1) throw new BusinessException(409, "运行状态已变化，请刷新后重试");
    }
}
