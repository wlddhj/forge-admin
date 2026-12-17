package com.forge.modules.ai.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.ai.agent.evaluation.EvaluationFormats;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.agent.evaluation.EvaluationRules;
import com.forge.modules.ai.agent.evaluation.EvaluationScenarios;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Skill;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Arm;
import com.forge.modules.ai.dto.agent.Evaluation.Choice;
import com.forge.modules.ai.dto.agent.Evaluation.Model;
import com.forge.modules.ai.dto.agent.Evaluation.ModelOption;
import com.forge.modules.ai.dto.agent.Evaluation.Options;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.SkillOption;
import com.forge.modules.ai.dto.agent.Evaluation.Start;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** 复用能力预览的有效配置和权限，不接受客户端指定提示词快照、模型地址或技能正文。 */
@Service
@RequiredArgsConstructor
public class EvaluationPlanner {
    private final AgentCapabilityService capabilities;
    private final EvaluationScenarios scenarios;
    private final AiModelConfigMapper models;
    private final AiModelResolver resolver;
    private final TenantSkillCatalog skills;
    private final EvaluationOverlay overlay;
    private final ObjectMapper json;

    /** 仅驻留在本次工作线程，不能通过接口或任务结果序列化。 */
    public record Side(Arm arm, AiModelConfig model, String system, String template) {}
    public record Prepared(Plan plan, Side base, Side candidate) {}

    /** 选择项按实际可用范围裁剪，技能选择仍须具备绑定权限。 */
    public Options options() {
        var available = models.selectList(new LambdaQueryWrapper<AiModelConfig>()
                .select(AiModelConfig::getId, AiModelConfig::getModelName)
                .eq(AiModelConfig::getStatus, 1).eq(AiModelConfig::getModelType, AiModelTypes.TEXT)
                .orderByAsc(AiModelConfig::getId)).stream().map(m -> new ModelOption(m.getId(), m.getModelName())).toList();
        return new Options(scenarios.targets(), available, canBind() ? skills.available().stream()
                .map(s -> new SkillOption(s.ref(), s.name())).toList() : List.of());
    }

    /** 提交、领取、重跑、试点均重建两侧，任何影响可复现性的变更都要求新建评测。 */
    public Prepared prepare(Start start, AiEvaluationSet set, Plan frozen) {
        if (!DigestUtil.sha256Hex(set.getContent()).equals(set.getFingerprint())) {
            throw new BusinessException(409, "样本版本校验失败");
        }
        var choice = start.choice();
        checkChoice(choice);
        var current = capabilities.resolve(start.agentId(), null, false);
        var view = current.view();
        if (!view.business() || current.definition() == null || view.globalOnly() || !view.enabled()
                || !scenarios.matches(current.config().getAgentCode(), set.getScenario())) {
            throw new BusinessException("请选择本场景已启用的业务 Agent");
        }
        if (!view.issues().isEmpty()) throw new BusinessException(view.issues().getFirst());
        var data = json.readValue(set.getContent(), Dataset.class);
        // 防止模块部署切换策略后，旧样本被静默解释成另一类试题。
        if (!set.getScenario().equals(data.scenario()) || current.definition().evaluationScenario().strategy() != data.grading()) {
            throw new BusinessException("场景的输出协议已变化，请新建评测集");
        }
        var base = side(current, choice, false, data.grading());
        var candidate = side(current, choice, true, data.grading());
        List<String> refs = view.skills().stream().map(Skill::ref).toList();
        // 继承时平台默认引用没有作用域前缀，显式选择时使用租户目录中的完整引用。
        var effective = "SKILL".equals(choice.factor()) && view.inherited()
                ? refs.stream().map(ref -> (AgentSkillCatalog.reserved(ref.split("@", 2)[0])
                        ? "builtin:" : "platform:") + ref).toList() : refs;
        boolean matches = current.decision().getId().equals(base.model().getId()) && effective.equals(base.arm().skills());
        String hash = hash(List.of(start, set.getFingerprint(), view.revision(), view.inherited(), view.skills(),
                base.arm(), candidate.arm(), matches));
        var plan = new Plan(start, set.getFingerprint(), view.agentName(), view.revision(), view.inherited(),
                view.inherited() ? List.of() : refs, base.arm(), candidate.arm(), matches, hash);
        if (frozen != null && !hash.equals(frozen.fingerprint())) {
            throw new BusinessException(409, "样本、配置、技能、模型或规则版本已变化，请重新发起评测");
        }
        return new Prepared(plan, base, candidate);
    }

    /** 试点已经生效，按线上实际值计算候选指纹。不能再叠加一次指导或用原计划替换现有绑定。 */
    public void verifyLive(Plan plan, Dataset dataset) {
        var current = capabilities.resolve(plan.start().agentId(), null, false);
        var view = current.view();
        boolean inherited = !"SKILL".equals(plan.start().choice().factor()) && plan.inherited();
        if (!view.business() || current.definition() == null || view.globalOnly() || !view.enabled()
                || !scenarios.matches(current.config().getAgentCode(), dataset.scenario())
                || current.definition().evaluationScenario().strategy() != dataset.grading()
                || !view.issues().isEmpty() || !view.revision().equals(plan.revision()) || inherited != view.inherited()
                || !describe(current, current.decision(), Objects.toString(current.config().getSystemPrompt(), ""),
                        view.skills().stream().map(Skill::ref).toList(), current.skillPrompt(), dataset.grading())
                        .arm().fingerprint().equals(plan.candidate().fingerprint())) {
            throw new BusinessException(409, "当前生效配置与试点候选不一致，请核对模型、指导、技能和授权后重新评测");
        }
    }

    private Side side(AgentCapabilityService.Resolved current, Choice choice, boolean candidate, Strategy strategy) {
        var config = current.config();
        var model = current.decision();
        String guidance = Objects.toString(config.getSystemPrompt(), "");
        var refs = current.view().skills().stream().map(Skill::ref).toList();
        var skillPrompt = current.skillPrompt();
        switch (choice.factor()) {
            case "MODEL" -> {
                var request = new ChatRequest();
                request.setModelId(candidate ? choice.candidateModel() : choice.baseModel());
                model = resolver.resolve(request);
                if (model == null) throw new BusinessException("模型不可用或未启用文本能力");
                if (current.definition().preferFastResponse()) model = resolver.forFastResponse(model);
            }
            case "CONFIG" -> {
                if (candidate) guidance = EvaluationOverlay.append(guidance, choice.guidance());
            }
            case "SKILL" -> {
                String ref = candidate ? choice.candidateSkill() : choice.baseSkill();
                refs = ref == null ? List.of() : List.of(ref);
                skillPrompt = refs.isEmpty() ? "" : AgentSkillCatalog.render(skills.resolve(refs, false, false));
            }
            default -> throw new BusinessException("不支持的对照类型");
        }
        return describe(current, model, guidance, refs, skillPrompt, strategy);
    }

    private Side describe(AgentCapabilityService.Resolved current, AiModelConfig model, String guidance,
                          List<String> refs, String skillPrompt, Strategy strategy) {
        var summary = new Model(model.getId(), model.getModelName(), overlay.modelStamp(model),
                model.getInputPrice(), model.getOutputPrice());
        String system = skillPrompt + guidance + "\n" + EvaluationFormats.instruction(strategy);
        String template = current.config().getUserPromptTemplate();
        String fingerprint = hash(Arrays.asList(EvaluationRules.version(strategy), current.view().revision(), summary,
                system, template, refs, current.definition().requiredInstructions(), current.definition().phases()));
        return new Side(new Arm(summary, refs, fingerprint), resolver.withOutputTokenLimit(model,
                strategy == Strategy.TEMPLATE || strategy == Strategy.SKILL ? 2048 : 768), system, template);
    }

    private String hash(Object value) {
        return DigestUtil.sha256Hex(json.writeValueAsString(value));
    }

    /** 单因素由服务端强制保证，禁止同时替换两个不同技能或借空值切换模型。 */
    private void checkChoice(Choice c) {
        boolean model = c.baseModel() != null || c.candidateModel() != null;
        boolean skill = c.baseSkill() != null || c.candidateSkill() != null;
        boolean config = c.guidance() != null;
        boolean valid = switch (c.factor()) {
            case "MODEL" -> !skill && !config && c.baseModel() != null && c.candidateModel() != null
                    && !c.baseModel().equals(c.candidateModel());
            case "CONFIG" -> !model && !skill && config && !c.guidance().isBlank();
            case "SKILL" -> !model && !config && skill && !Objects.equals(c.baseSkill(), c.candidateSkill())
                    && (c.baseSkill() == null || c.candidateSkill() == null
                    || c.baseSkill().split("@", 2)[0].equals(c.candidateSkill().split("@", 2)[0]));
            default -> false;
        };
        if (!valid) throw new BusinessException("每次只允许改变一个因素，基准与候选必须不同");
        if (skill && !canBind() || config && !has("ai:agent:config")) throw new BusinessException(403, "无权评测该配置");
    }

    /** 评测权限不代替原技能目录和绑定权限。 */
    public static boolean canBind() {
        return has("ai:tenant-skill:query") && has("ai:tenant-skill:bind");
    }

    /** 按当前登录主体或后台恢复的最新授权判断。 */
    public static boolean has(String permission) {
        var auth = SecurityHelper.getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }
}
