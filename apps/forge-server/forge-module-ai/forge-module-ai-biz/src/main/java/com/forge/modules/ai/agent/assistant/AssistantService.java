package com.forge.modules.ai.agent.assistant;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.application.ApplicationCatalog;
import com.forge.modules.ai.agent.memory.MemoryService;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.AssistantDtos.Change;
import com.forge.modules.ai.dto.agent.AssistantDtos.Profile;
import com.forge.modules.ai.dto.agent.AssistantDtos.Reference;
import com.forge.modules.ai.dto.agent.AssistantDtos.Reset;
import com.forge.modules.ai.dto.agent.AssistantDtos.Setting;
import com.forge.modules.ai.dto.agent.AssistantDtos.Target;
import com.forge.modules.ai.dto.agent.AssistantDtos.Turn;
import com.forge.modules.ai.dto.agent.MemoryDtos.Toggle;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiAssistantMapper;
import com.forge.modules.ai.mapper.AiMemoryMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.forge.modules.ai.agent.assistant.AssistantAccess.has;

/** 本人默认目标和本轮参考资料。工作台的任务与应用直接由原接口鉴权，不另建跨来源数据副本。 */
@Service
@RequiredArgsConstructor
public class AssistantService {
    private final TenantProperties tenants;
    private final AiAssistantMapper settings;
    private final ApplicationCatalog catalog;
    private final AiModelConfigMapper models;
    private final MemoryService memory;
    private final AiMemoryMapper memories;

    private long tenant() {
        if (!has("ai:assistant:query")) throw new BusinessException(403, "无权访问个人助手");
        return TenantSkillScope.checkUser(tenants);
    }

    /** 每次使用本人设置时重新求交集，目标失权只返回重选标记，不切换到其他模型。 */
    @Transactional(readOnly = true)
    public Profile profile() {
        long tenant = tenant();
        var row = Objects.requireNonNullElse(settings.setting(tenant, UserContext.getCurrentUserId()),
                new Setting(null, 0, 0));
        var choices = targets();
        boolean unavailable = row.targetKey() != null && choices.stream().noneMatch(t -> t.key().equals(row.targetKey()));
        return new Profile(unavailable ? null : row.targetKey(), unavailable, row.revision(), row.methodEpoch(),
                choices, has("ai:memory:use") ? memory.setting() : null);
    }

    // 模型目录只返回启用的文本模型，禁止把密钥、提示词和团队内部配置带到助手页面。
    private List<Target> targets() {
        var result = new ArrayList<Target>();
        if (!has("ai:chat:list", "ai:chat:query", "ai:chat:create")) return result;
        if (has("ai:model:query")) {
            models.selectList(new LambdaQueryWrapper<AiModelConfig>()
                    .select(AiModelConfig::getId, AiModelConfig::getModelName)
                    .eq(AiModelConfig::getStatus, 1).eq(AiModelConfig::getModelType, AiModelTypes.TEXT)
                    .orderByDesc(AiModelConfig::getIsDefault).orderByAsc(AiModelConfig::getId))
                    .forEach(m -> result.add(new Target("model:" + m.getId(), m.getModelName())));
        }
        if (has("ai:agent:run")) {
            catalog.chatTargets().forEach(entry -> result.add(new Target(entry.key(), entry.name())));
        }
        return List.copyOf(result);
    }

    /** 只有当前可用目录中的键才能保存。取消默认不影响记忆或已选方法。 */
    @Transactional(rollbackFor = Exception.class)
    public void change(Change input) {
        long tenant = tenant();
        if (input.targetKey() != null && targets().stream().noneMatch(t -> t.key().equals(input.targetKey()))) {
            throw new BusinessException(404, "对话目标已停用或无权访问，请重新选择");
        }
        save(tenant, input.targetKey(), input.revision(), false);
    }

    /** 关闭已授权的召回、清除默认并使旧方法选择失效。任一版本冲突都回滚，不删除方法、记忆和任务。 */
    @Transactional(rollbackFor = Exception.class)
    public void reset(Reset input) {
        long tenant = tenant();
        save(tenant, null, input.revision(), true);
        if (has("ai:memory:use")) {
            if (input.memoryRevision() == null) throw conflict();
            memory.toggle(new Toggle(false, input.memoryRevision()));
        } else if (input.memoryRevision() != null) {
            throw conflict();
        }
    }

    private void save(long tenant, String key, int revision, boolean reset) {
        long user = UserContext.getCurrentUserId();
        // 按命令类型分开映射。首次插入冲突时直接报错，不能改走更新覆盖另一页面的选择。
        int rows = revision == 0
                ? settings.insertSetting(tenant, user, key, reset)
                : settings.updateSetting(tenant, user, key, revision, reset);
        if (rows != 1) throw conflict();
    }

    private BusinessException conflict() {
        return new BusinessException(409, "个人设置或权限已变化，请刷新后重试");
    }

    /** 只展示本人本轮选中的原版本。退出召回、修改、删除、过期、重置和撤权都能即时收窄结果。 */
    @Transactional(readOnly = true)
    public Turn turn(Long runId, Long replyId) {
        long tenant = tenant();
        long user = UserContext.getCurrentUserId();
        if ((runId == null) == (replyId == null)) throw new BusinessException(400, "请选择一条回复或运行");
        if (!has(runId == null ? "ai:chat:query" : "ai:agent:query")) throw new BusinessException(403, "无权查看该轮对话");
        if (!settings.ownsTurn(tenant, user, runId, replyId)) throw new BusinessException(404, "本轮对话不存在");
        var refs = has("ai:memory:use") ? memories.selected(tenant, user, runId, replyId).stream()
                .map(row -> new Reference(row.getScopeType(), row.getContent())).toList() : List.<Reference>of();
        var method = AssistantAccess.methods() ? settings.selected(tenant, user, runId, replyId) : null;
        return new Turn(refs, method);
    }
}
