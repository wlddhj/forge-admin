package com.forge.modules.ai.agent.skill;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentChatSources;
import com.forge.modules.ai.dto.response.AgentSkillsResponse;
import com.forge.modules.ai.dto.response.AgentSkillsResponse.Skill;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 合并内置技能和平台已发布版本。按固定引用解析，每次启动和恢复时重查发布状态。 */
@Component
@Slf4j
@RequiredArgsConstructor
public final class AgentSkillCatalog {
    private final AiSkillVersionMapper versions;
    private final TenantSkillCatalog tenantCatalog;

    /** 只在技能包内向租户目录提供不可变的内置定义。 */
    static List<Skill> builtins() {
        return BuiltIns.CATALOG;
    }

    /** 独立 Agent 才能应用租户覆盖。空数组是显式禁用，不能降级成平台默认。 */
    public Optional<List<String>> override(AiAgentConfig config) {
        if (!ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey()) || config.getId() == null) {
            return Optional.empty();
        }
        return tenantCatalog.standalone(config.getId());
    }

    /** 仅供服务端试跑。返回给管理端时只投影版本引用和摘要，方法正文只能进入模型。 */
    public record Preview(boolean inherited, List<AgentCapabilityDtos.Skill> versions, String prompt) {}

    /** 复用新运行的优先级和版本校验。只读解析不加写锁、不插入运行，显式空绑定不会继承默认。 */
    public Preview preview(AiAgentConfig config, boolean globalOnly) {
        var override = globalOnly ? Optional.<List<String>>empty() : override(config);
        var resolved = override.isPresent() ? tenantCatalog.resolve(override.get(), false, false) : resolve(bindings(config));
        var versions = resolved.stream().map(skill -> new AgentCapabilityDtos.Skill(skill.ref(), digest(skill))).toList();
        return new Preview(override.isEmpty(), versions, resolved.isEmpty() ? "" : render(resolved));
    }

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
    public AgentSkillsResponse describe(AiAgentConfig config, boolean showContent) {
        var refs = bindings(config);
        var catalog = new ArrayList<>(BuiltIns.CATALOG);
        for (var row : versions.selectList(new LambdaQueryWrapper<AiSkillVersion>()
                .eq(AiSkillVersion::getState, "ACTIVE")
                .orderByAsc(AiSkillVersion::getSkillCode).orderByDesc(AiSkillVersion::getVersionNo))) {
            try {
                var skill = published(row);
                catalog.add(showContent ? skill : new Skill(skill.ref(), skill.name(), skill.description(), ""));
            } catch (BusinessException invalid) {
                // 损坏的版本禁止运行和新绑定。保留原引用，管理员仍可修复其他绑定或解绑。
                log.warn("平台技能版本校验失败，已从可选目录中排除，版本记录编号 {}", row.getId());
            }
        }
        return new AgentSkillsResponse(refs, catalog, AgentSkillUpdateRequest.LIMIT);
    }

    /** 内置编码在全局保留，禁止平台草稿覆盖现有方法。 */
    public static boolean reserved(String code) {
        return BuiltIns.CATALOG.stream().anyMatch(item -> item.ref().startsWith(code + "@"));
    }

    /** 仅平台版本需要和停用、撤回协调。旧配置和纯内置绑定不增加数据库事务。 */
    public static boolean hasPlatformBinding(AiAgentConfig config) {
        return config.getSkillBindings() != null && config.getSkillBindings().stream()
                .anyMatch(ref -> BuiltIns.CATALOG.stream().noneMatch(skill -> skill.ref().equals(ref)));
    }

    /** 返回当前配置的绑定顺序，不加载其他技能正文。 */
    public static List<String> bindings(AiAgentConfig config) {
        if (!ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey())) {
            throw new BusinessException("当前编排图不支持技能绑定");
        }
        return config.getSkillBindings() == null ? List.of() : config.getSkillBindings();
    }

    /** 审核指纹同时覆盖目录元数据和正文。长度前缀消除字段分隔歧义。 */
    public static String fingerprint(String code, String name, String description, String body) {
        return DigestUtil.sha256Hex(code + ":" + name.length() + ":" + name + description.length() + ":" + description + body);
    }

    /** 校验不可变版本的编码和审核指纹，损坏的发布内容不能进入模型。 */
    public static Skill published(AiSkillVersion row) {
        if (reserved(row.getSkillCode()) || !(row.getSkillCode() + "@" + row.getVersionNo()).equals(row.getSkillRef())
                || !fingerprint(row.getSkillCode(), row.getSkillName(), row.getDescription(), row.getInstructions())
                .equals(row.getContentHash())) {
            throw new BusinessException("平台技能版本校验失败");
        }
        return new Skill(row.getSkillRef(), row.getSkillName(), row.getDescription(), row.getInstructions());
    }

    /** 逐项精确解析固定版本。配置写入和执行前共用校验，不接受相同编码的多个版本。 */
    public List<Skill> resolve(List<String> refs) {
        return resolve(refs, false, false);
    }

    /** 绑定事务内锁定发布行，和停用或撤回串行。 */
    public void validateForBinding(List<String> refs) {
        resolve(refs, false, true);
    }

    private List<Skill> resolve(List<String> refs, boolean resume, boolean lock) {
        if (refs == null || refs.size() > AgentSkillUpdateRequest.LIMIT) {
            throw new BusinessException("技能绑定数量无效");
        }
        var available = new ArrayList<>(BuiltIns.CATALOG);
        var custom = refs.stream().filter(ref -> available.stream().noneMatch(item -> item.ref().equals(ref))).toList();
        if (!custom.isEmpty()) {
            var query = new LambdaQueryWrapper<AiSkillVersion>().in(AiSkillVersion::getSkillRef, custom);
            if (lock) query.last("FOR UPDATE");
            for (var row : versions.selectList(query)) {
                if ("ACTIVE".equals(row.getState()) || resume && "DISABLED".equals(row.getState())) {
                    available.add(published(row));
                }
            }
        }
        var codes = new HashSet<String>();
        var skills = new ArrayList<Skill>();
        for (var ref : refs) {
            var skill = available.stream().filter(item -> item.ref().equals(ref)).findFirst()
                    .orElseThrow(() -> new BusinessException("技能版本不可用，请重新绑定"));
            if (!codes.add(ref.substring(0, ref.indexOf('@')))) {
                throw new BusinessException("同一技能只能绑定一个版本");
            }
            skills.add(skill);
        }
        return skills;
    }

    /** 启动单 Agent 时合并技能指纹，保留原有业务阶段及预算。无绑定不改变历史快照格式。 */
    public void snapshot(AiAgentConfig config, AiAgentRun run, ObjectMapper json) {
        if (config.getSkillBindings() == null || config.getSkillBindings().isEmpty()) return;
        var resolved = resolve(bindings(config), false, true);
        ObjectNode profile = run.getExecutionProfile() == null ? json.createObjectNode()
                : (ObjectNode) json.readTree(run.getExecutionProfile());
        writeEntries(profile, resolved);
        run.setExecutionProfile(json.writeValueAsString(profile));
    }

    /** 独立 Agent 的租户引用只从本次读取的绑定产生，保留业务运行已记录的规则和预算。 */
    public void snapshotOverride(List<String> refs, AiAgentRun run, ObjectMapper json) {
        if (refs.isEmpty()) return;
        var profile = run.getExecutionProfile() == null ? json.createObjectNode()
                : (ObjectNode) json.readTree(run.getExecutionProfile());
        profile.put("skillTenant", Long.toString(tenantCatalog.owner()));
        writeEntries(profile, tenantCatalog.resolve(refs, false, true));
        run.setExecutionProfile(json.writeValueAsString(profile));
    }

    /** 团队不继承独立 Agent。任一角色绑定后，连同未绑定的角色和团队身份一起固定。 */
    public void snapshotTeam(List<AiAgentTeamMember> members, AiAgentRun run, ObjectMapper json) {
        var selected = tenantCatalog.team(run.getTeamId());
        if (selected.isEmpty()) return;
        var roles = roles(members);
        if (!roles.containsAll(selected.keySet())) throw new BusinessException("团队成员已变更，请刷新配置");
        var profile = json.createObjectNode();
        profile.put("skillTenant", Long.toString(tenantCatalog.owner()));
        profile.put("skillTeam", run.getTeamId().toString());
        var entries = profile.putArray("teamSkills");
        for (var id : roles) {
            var target = entries.addObject().put("agentId", id.toString());
            writeEntries(target, tenantCatalog.resolve(selected.getOrDefault(id, List.of()), false, true));
        }
        run.setExecutionProfile(json.writeValueAsString(profile));
    }

    private Set<Long> roles(List<AiAgentTeamMember> members) {
        var ids = new TreeSet<Long>();
        ids.add(0L);
        for (var member : members) {
            if (member.getAgentId() == null || !ids.add(member.getAgentId())) throw new BusinessException("团队角色无效");
        }
        return ids;
    }

    private void writeEntries(ObjectNode profile, List<Skill> resolved) {
        var entries = profile.putArray("skills");
        for (var skill : resolved) {
            entries.addObject().put("ref", skill.ref()).put("sha256", digest(skill));
        }
    }

    /** 主管和每个专家仅拿到自己的提示段落。成员身份集合变化或授权缺失时，禁止恢复审批。 */
    public Map<Long, String> teamPrompts(AiAgentRun run, List<AiAgentTeamMember> members, ObjectMapper json) {
        var result = new TreeMap<Long, String>();
        restoreTeam(run, members, json).forEach((id, skills) -> result.put(id, skills.isEmpty() ? "" : render(skills)));
        return Map.copyOf(result);
    }

    private Map<Long, List<Skill>> restoreTeam(AiAgentRun run, List<AiAgentTeamMember> members, ObjectMapper json) {
        if (run.getExecutionProfile() == null) return Map.of();
        var profile = json.readTree(run.getExecutionProfile());
        var entries = profile.path("teamSkills");
        if (!entries.isArray() || !run.getTeamId().toString().equals(profile.path("skillTeam").asText())
                || !Long.toString(tenantCatalog.owner()).equals(profile.path("skillTenant").asText())) {
            throw new BusinessException("团队技能快照范围无效");
        }
        var allowed = roles(members);
        var result = new TreeMap<Long, List<Skill>>();
        for (var role : entries) {
            long id = role.path("agentId").asLong(-1);
            var skills = role.path("skills");
            if (!allowed.remove(id) || !skills.isArray()) throw new BusinessException("团队角色与技能快照不一致");
            result.put(id, skills.isEmpty() ? List.of() : restore(skills, true, false));
        }
        if (!allowed.isEmpty()) throw new BusinessException("团队角色与技能快照不一致");
        return Map.copyOf(result);
    }

    /**
     * 首次运行和审批恢复都只使用本轮快照。旧运行不追补技能，缺版或摘要变化时在执行工具前终止。
     * 返回值仅用于模型输入，不参与授权、模板替换或检查点存储。
     */
    public String prompt(String profile, ObjectMapper json) {
        var active = snapshotSkills(profile, json, false);
        return active.isEmpty() ? "" : render(active);
    }

    /** 回看只给出当时固定的版本与名称。沿用原快照的租户、授权及内容校验，不从当前 Agent 绑定补写历史。 */
    public List<AgentChatSources.Skill> sources(AiAgentRun run, List<AiAgentTeamMember> members, ObjectMapper json,
                                                boolean platform, boolean tenant) {
        if (run.getExecutionProfile() == null) return List.of();
        var result = new ArrayList<AgentChatSources.Skill>();
        if (run.getTeamId() == null) {
            for (var skill : snapshotSkills(run.getExecutionProfile(), json, false)) {
                if (visible(skill.ref(), platform, tenant)) {
                    result.add(new AgentChatSources.Skill(null, skill.ref(), skill.name()));
                }
            }
        } else {
            restoreTeam(run, members, json).forEach((id, skills) -> {
                for (var skill : skills) {
                    if (visible(skill.ref(), platform, tenant)) {
                        result.add(new AgentChatSources.Skill(id.toString(), skill.ref(), skill.name()));
                    }
                }
            });
        }
        return List.copyOf(result);
    }

    // 内置技能随对话使用。平台与租户自建技能分别受原目录权限约束，正文一律不返回。
    private boolean visible(String ref, boolean platform, boolean tenant) {
        if (ref.startsWith("builtin:") || BuiltIns.CATALOG.stream().anyMatch(item -> item.ref().equals(ref))) return true;
        return ref.startsWith("tenant:") ? tenant : platform;
    }

    /** 业务写命令不再调用模型，在写入事务中按原快照锁定版本与授权，避免校验后被并发撤销。 */
    public void validateForCommand(String profile, ObjectMapper json) {
        snapshotSkills(profile, json, true);
    }

    private List<Skill> snapshotSkills(String profile, ObjectMapper json, boolean lock) {
        if (profile == null) return List.of();
        JsonNode root;
        try {
            root = json.readTree(profile);
        } catch (RuntimeException invalid) {
            throw new BusinessException("Agent 运行快照无法解析");
        }
        if (root == null || !root.isObject()) throw new BusinessException("Agent 运行快照格式错误");
        JsonNode entries = root.get("skills");
        boolean scoped = root.has("skillTenant");
        if (scoped && (!Long.toString(tenantCatalog.owner()).equals(root.path("skillTenant").asText()) || entries == null)) {
            throw new BusinessException("技能快照与当前租户不一致");
        }
        return entries == null ? List.of() : restore(entries, scoped, lock);
    }

    private List<Skill> restore(JsonNode entries, boolean scoped, boolean lock) {
        if (!entries.isArray() || entries.isEmpty() || entries.size() > AgentSkillUpdateRequest.LIMIT) {
            throw new BusinessException("技能快照格式错误");
        }
        var refs = new ArrayList<String>();
        for (JsonNode entry : entries) refs.add(entry.path("ref").asText(""));
        var skills = scoped ? tenantCatalog.resolve(refs, true, lock) : resolve(refs, true, lock);
        for (int i = 0; i < skills.size(); i++) {
            if (!digest(skills.get(i)).equals(entries.get(i).path("sha256").asText(""))) {
                throw new BusinessException("技能版本内容与运行快照不一致");
            }
        }
        return skills;
    }

    /** 试跑和运行共用技能段落及约束提示，避免两条路径传给模型的工作方法不同。 */
    public static String render(List<Skill> skills) {
        var text = new StringBuilder("以下技能仅提供工作方法，须遵守任务规则、工具授权与输出格式。\n");
        for (var skill : skills) {
            text.append("【").append(skill.name()).append("】\n").append(skill.instructions()).append('\n');
        }
        return text.append('\n').toString();
    }

    private static String digest(Skill skill) {
        return DigestUtil.sha256Hex(skill.name() + "\n" + skill.instructions());
    }
}
