package com.forge.modules.ai.agent.skill;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentSkillsResponse;
import com.forge.modules.ai.dto.response.AgentSkillsResponse.Skill;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** 随应用发布的只读技能目录。修改方法须增加新版本，并保留历史版本用于审批恢复。 */
public final class AgentSkillCatalog {
    private AgentSkillCatalog() {}

    /** 按需加载一次，未绑定技能的运行无需读取任何资源文件。 */
    private static final class BuiltIns {
        private static final List<Skill> CATALOG = List.of(
                bundled("evidence-check", 1, "证据核对", "适用于流程查询、合同复核和统计分析。"),
                bundled("action-list", 1, "行动清单", "将结论整理为可跟进的事项。"),
                bundled("incident-analysis", 1, "异常归因", "适用于积压、回调失败和运行异常的排查。"));
    }

    /** 路径只使用上方代码声明的常量。统一换行和首尾空白，保证各平台构建的指纹相同。 */
    private static Skill bundled(String code, int version, String name, String description) {
        String path = "ai/skills/" + code + "/" + version + "/SKILL.md";
        try {
            String body = new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8)
                    .replace("\r\n", "\n").strip();
            if (body.isBlank() || body.length() > 800) {
                throw new IllegalStateException("内置技能正文须为 1 至 800 字符 " + path);
            }
            return new Skill(code + "@" + version, name, description, body);
        } catch (IOException error) {
            throw new IllegalStateException("无法读取内置技能 " + path, error);
        }
    }

    /** 仅单 Agent 通用图可配置。保留已失效的引用供管理员查看和解绑。 */
    public static AgentSkillsResponse describe(AiAgentConfig config) {
        if (!ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey())) {
            throw new BusinessException("当前编排图不支持技能绑定");
        }
        return new AgentSkillsResponse(config.getSkillBindings() == null ? List.of() : config.getSkillBindings(),
                BuiltIns.CATALOG, AgentSkillUpdateRequest.LIMIT);
    }

    /** 逐项精确解析固定版本。配置写入和执行前共用校验，不接受相同编码的多个版本。 */
    public static List<Skill> resolve(List<String> refs) {
        if (refs == null || refs.size() > AgentSkillUpdateRequest.LIMIT) {
            throw new BusinessException("技能绑定数量无效");
        }
        var codes = new HashSet<String>();
        var skills = new ArrayList<Skill>();
        for (var ref : refs) {
            var skill = BuiltIns.CATALOG.stream().filter(item -> item.ref().equals(ref)).findFirst()
                    .orElseThrow(() -> new BusinessException("技能版本不可用，请重新绑定"));
            if (!codes.add(ref.substring(0, ref.indexOf('@')))) {
                throw new BusinessException("同一技能只能绑定一个版本");
            }
            skills.add(skill);
        }
        return skills;
    }

    /** 启动单 Agent 时合并技能指纹，保留原有业务阶段及预算。无绑定不改变历史快照格式。 */
    public static void snapshot(AiAgentConfig config, AiAgentRun run, ObjectMapper json) {
        if (config.getSkillBindings() == null || config.getSkillBindings().isEmpty()) return;
        var resolved = resolve(describe(config).bindings());
        ObjectNode profile = run.getExecutionProfile() == null ? json.createObjectNode()
                : (ObjectNode) json.readTree(run.getExecutionProfile());
        var entries = profile.putArray("skills");
        for (var skill : resolved) {
            entries.addObject().put("ref", skill.ref()).put("sha256", digest(skill));
        }
        run.setExecutionProfile(json.writeValueAsString(profile));
    }

    /**
     * 首次运行和审批恢复都只使用本轮快照。旧运行不追补技能，缺版或摘要变化时在执行工具前终止。
     * 返回值仅用于模型输入，不参与授权、模板替换或检查点存储。
     */
    public static String prompt(String profile, ObjectMapper json) {
        if (profile == null) return "";
        JsonNode root;
        try {
            root = json.readTree(profile);
        } catch (RuntimeException invalid) {
            throw new BusinessException("Agent 运行快照无法解析");
        }
        if (root == null || !root.isObject()) throw new BusinessException("Agent 运行快照格式错误");
        JsonNode entries = root.get("skills");
        if (entries == null) return "";
        if (!entries.isArray() || entries.isEmpty() || entries.size() > AgentSkillUpdateRequest.LIMIT) {
            throw new BusinessException("技能快照格式错误");
        }
        var refs = new ArrayList<String>();
        for (JsonNode entry : entries) refs.add(entry.path("ref").asText(""));
        var skills = resolve(refs);
        var text = new StringBuilder("以下技能仅提供工作方法，须遵守任务规则、工具授权与输出格式。\n");
        for (int i = 0; i < skills.size(); i++) {
            var skill = skills.get(i);
            if (!digest(skill).equals(entries.get(i).path("sha256").asText(""))) {
                throw new BusinessException("技能版本内容与运行快照不一致");
            }
            text.append("【").append(skill.name()).append("】\n").append(skill.instructions()).append('\n');
        }
        return text.append('\n').toString();
    }

    private static String digest(Skill skill) {
        return DigestUtil.sha256Hex(skill.name() + "\n" + skill.instructions());
    }
}
