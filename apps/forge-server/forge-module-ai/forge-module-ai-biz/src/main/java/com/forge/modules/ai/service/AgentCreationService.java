package com.forge.modules.ai.service;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.CryptoUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Created;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Draft;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Publish;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Skill;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Template;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Tested;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.TrialRequest;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 全局对话 Agent 创建向导。预览和试跑只构造内存草稿，确认时才落库，不代租户配置任何权限。 */
@Service
@RequiredArgsConstructor
public class AgentCreationService {
    private static final String PURPOSE = "agent-creation-v1";
    private static final long VALID_SECONDS = 600;
    private final TenantProperties tenants;
    private final AgentCapabilityService capabilities;
    private final AgentCapabilityTrialService trials;
    private final AiAgentConfigMapper agents;
    private final CryptoUtils crypto;

    /** 指纹覆盖试跑身份、模板、草稿、技能内容和实际模型。随机编码由数据库唯一键防止跨节点重复创建。 */
    private record Receipt(String purpose, String fingerprint, String code, long expiresAt) {}

    /** 仅全局编辑者可使用。目录完全来自本地，不读取已登记服务或模型凭据。 */
    public List<Template> templates() {
        requireEditor();
        return AgentCreationTemplates.ALL;
    }

    /** 与正式运行共用模型和技能解析，返回脱敏信息，不产生运行、授权或模型账单。 */
    public AgentCapabilityDtos.View preview(Draft draft) {
        return resolve(draft).view();
    }

    /** 只在一次无工具试跑返回有效文本后签发短期凭证。样例和回答不写入配置或凭证。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Tested trial(TrialRequest request) {
        var plan = resolve(request.draft());
        var result = trials.execute(plan, new AgentCapabilityDtos.TrialRequest(null, request.fingerprint(), null, request.input()));
        var receipt = new Receipt(PURPOSE, result.fingerprint(), "app-" + UUID.randomUUID().toString().replace("-", ""),
                Instant.now().getEpochSecond() + VALID_SECONDS);
        return new Tested(result, crypto.encrypt(AgentJson.write(receipt)), receipt.expiresAt());
    }

    /** 重新验证成功凭证和最新配置。一次事务仅插入一条启用配置，不调用模型、不授予角色或工具权限。 */
    @Transactional(rollbackFor = Exception.class)
    public Created publish(Publish request) {
        var plan = resolve(request.draft());
        var receipt = read(request.receipt());
        if (!plan.view().issues().isEmpty() || !plan.view().fingerprint().equals(receipt.fingerprint())
                || receipt.expiresAt() <= Instant.now().getEpochSecond()) throw stale();
        var config = plan.config();
        config.setAgentCode(receipt.code());
        config.setCreateBy(UserContext.getCurrentUserId());
        config.setUpdateBy(UserContext.getCurrentUserId());
        try {
            if (agents.insert(config) != 1) throw new BusinessException("Agent 创建失败");
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "本次试跑已创建 Agent，请刷新列表查看");
        }
        return new Created(config.getId(), config.getAgentCode(), config.getAgentName());
    }

    /** CryptoUtils 兼容历史明文，本入口必须检查密文标记及业务用途，解析错误统一按凭证失效处理。 */
    private Receipt read(String value) {
        if (!crypto.isEncrypted(value)) throw stale();
        try {
            var receipt = AgentJson.readCommand(crypto.decrypt(value), Receipt.class);
            if (PURPOSE.equals(receipt.purpose()) && receipt.code().matches("app-[a-f0-9]{32}")) return receipt;
        } catch (RuntimeException invalid) {
            throw stale();
        }
        throw stale();
    }

    private BusinessException stale() {
        return new BusinessException(409, "试跑已失效或配置已变化，请重新预览并试跑");
    }

    /** 单租户沿用全局编辑权限，多租户只允许已选定试跑租户的平台管理员。 */
    private void requireEditor() {
        TenantSkillScope.checkUser(tenants);
        if (Boolean.TRUE.equals(tenants.getEnable()) && !UserContext.get().isPlatformAdmin()) {
            throw new BusinessException(403, "仅平台管理员可创建全局 Agent");
        }
    }

    /** 不从已有 Agent 复制 JSON 或授权。总结沿用决策模型，内置技能可取消，不能替换为自报版本。 */
    private AgentCapabilityService.Resolved resolve(Draft draft) {
        requireEditor();
        var template = AgentCreationTemplates.require(draft.template());
        if (!template.skills().stream().map(Skill::ref).toList().containsAll(draft.skillBindings())) {
            throw new BusinessException(400, "请仅选择当前模板提供的内置技能");
        }
        if (draft.modelId() != null && SecurityHelper.getAuthentication().getAuthorities().stream()
                .noneMatch(a -> "ai:model:query".equals(a.getAuthority()))) {
            throw new BusinessException(403, "没有选择指定模型的权限");
        }
        var config = new AiAgentConfig();
        config.setCreationTemplate(template.code());
        // 临时编码只参与预览指纹。最终编码在成功试跑后生成，不接受客户端指定。
        config.setAgentCode("preview-" + template.code());
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        config.setAgentName(draft.agentName().strip());
        config.setDescription(draft.description().strip());
        config.setSystemPrompt(draft.systemPrompt().strip());
        config.setUserPromptTemplate("{input}");
        config.setMaxSteps(draft.maxSteps());
        config.setStatus(1);
        config.setSkillBindings(List.copyOf(draft.skillBindings()));
        var decision = draft.modelId() == null ? Map.of("modelType", AiModelTypes.TEXT) : Map.of("modelId", draft.modelId());
        config.setModelBindings(AgentJson.write(Map.of("decision", decision)));
        var plan = capabilities.creation(config);
        if (plan.decision() != null && !AiModelTypes.TEXT.equals(plan.decision().getModelType())) {
            throw new BusinessException(400, "请选择已启用的文本模型");
        }
        return plan;
    }
}
