package com.forge.modules.ai.agent.skill;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentSkillsResponse.Skill;
import com.forge.modules.ai.entity.AiSkillGrant;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.entity.AiTenantSkillBinding;
import com.forge.modules.ai.entity.AiTenantSkillVersion;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** 按显式来源解析租户绑定。运行与审批恢复必须重新查版本和平台授权，禁止回退到同名技能。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class TenantSkillCatalog {
    private static final String BUILTIN = "builtin:";
    private static final String PLATFORM = "platform:";
    private static final String PRIVATE = "tenant:";
    private final AiSkillVersionMapper platform;
    private final AiTenantSkillVersionMapper local;
    private final AiSkillGrantMapper grants;
    private final AiTenantSkillBindingMapper bindings;
    private final TenantProperties tenants;
    private final ObjectMapper json;

    /** 运行、恢复时从当前上下文取租户。 */
    long owner() {
        return TenantSkillScope.current(tenants);
    }

    /** 空 Optional 表示继承，显式保存空数组表示禁用。 */
    public Optional<List<String>> standalone(long agentId) {
        var row = bindings.selectOne(new LambdaQueryWrapper<AiTenantSkillBinding>()
                .eq(AiTenantSkillBinding::getTenantId, owner()).eq(AiTenantSkillBinding::getTeamId, 0L)
                .eq(AiTenantSkillBinding::getAgentId, agentId));
        return Optional.ofNullable(row).map(AiTenantSkillBinding::getBindings).map(this::read);
    }

    /** 主管键为零。专家以稳定 Agent 编号定位，按编号排序便于一致地锁定发布版本。 */
    public Map<Long, List<String>> team(long teamId) {
        var records = bindings.selectList(new LambdaQueryWrapper<AiTenantSkillBinding>()
                .eq(AiTenantSkillBinding::getTenantId, owner()).eq(AiTenantSkillBinding::getTeamId, teamId)
                .isNotNull(AiTenantSkillBinding::getBindings));
        var result = new TreeMap<Long, List<String>>();
        for (var row : records) {
            var refs = read(row.getBindings());
            if (!refs.isEmpty()) result.put(row.getAgentId(), refs);
        }
        return result;
    }

    /** 服务端存储也要校验。无效 JSON 不能视为继承平台配置。 */
    public List<String> read(String value) {
        try {
            List<String> refs = json.readValue(value, new TypeReference<>() {});
            return List.copyOf(refs);
        } catch (RuntimeException malformed) {
            throw new BusinessException("租户技能绑定格式错误");
        }
    }

    /** 目录仅列出内置、明确授权的可用平台版本和本租户可用版本。 */
    public List<Skill> available() {
        long tenant = owner();
        var result = new ArrayList<Skill>();
        for (var builtin : AgentSkillCatalog.builtins()) result.add(scoped(BUILTIN, builtin));
        var granted = grants.selectList(new LambdaQueryWrapper<AiSkillGrant>()
                .eq(AiSkillGrant::getTenantId, tenant).eq(AiSkillGrant::getGranted, true))
                .stream().map(AiSkillGrant::getSkillRef).toList();
        if (!granted.isEmpty()) {
            append(result, PLATFORM, platform.selectList(new LambdaQueryWrapper<AiSkillVersion>()
                    .eq(AiSkillVersion::getState, "ACTIVE").in(AiSkillVersion::getSkillRef, granted)
                    .orderByAsc(AiSkillVersion::getSkillCode).orderByDesc(AiSkillVersion::getVersionNo)));
        }
        append(result, PRIVATE, local.selectList(new LambdaQueryWrapper<>(AiTenantSkillVersion.class)
                .eq(AiTenantSkillVersion::getTenantId, tenant).eq(AiTenantSkillVersion::getState, "ACTIVE")
                .orderByAsc(AiTenantSkillVersion::getSkillCode).orderByDesc(AiTenantSkillVersion::getVersionNo)));
        return result;
    }

    private void append(List<Skill> result, String prefix, List<? extends AiSkillVersion> rows) {
        for (var row : rows) {
            try {
                result.add(scoped(prefix, AgentSkillCatalog.published(row)));
            } catch (BusinessException invalid) {
                log.warn("租户目录排除校验失败的技能，来源 {} 版本编号 {}", prefix, row.getId());
            }
        }
    }

    private Skill scoped(String prefix, Skill skill) {
        return new Skill(prefix + skill.ref(), skill.name(), skill.description(), skill.instructions());
    }

    /** 新绑定及启动在短事务中锁定版本和授权。恢复允许普通停用，不允许撤权或紧急撤回。 */
    public List<Skill> resolve(List<String> refs, boolean resume, boolean lock) {
        long tenant = owner();
        if (refs == null || refs.size() > AgentSkillUpdateRequest.LIMIT) throw unavailable();
        var unique = new HashSet<String>();
        var result = new ArrayList<Skill>();
        for (String ref : refs) {
            if (ref == null || !ref.matches("(builtin|tenant|platform):[a-z][a-z0-9-]{1,47}@[1-9][0-9]{0,9}")
                    || !unique.add(ref.substring(0, ref.indexOf('@')))) throw unavailable();
            String raw = ref.substring(ref.indexOf(':') + 1);
            if (ref.startsWith(BUILTIN)) {
                var item = AgentSkillCatalog.builtins().stream().filter(i -> raw.equals(i.ref())).findFirst()
                        .orElseThrow(this::unavailable);
                result.add(scoped(BUILTIN, item));
                continue;
            }
            AiSkillVersion version;
            if (ref.startsWith(PLATFORM)) {
                var query = new LambdaQueryWrapper<AiSkillVersion>().eq(AiSkillVersion::getSkillRef, raw);
                if (lock) query.last("FOR UPDATE");
                version = platform.selectOne(query);
                var access = new LambdaQueryWrapper<AiSkillGrant>().eq(AiSkillGrant::getTenantId, tenant)
                        .eq(AiSkillGrant::getSkillRef, raw).eq(AiSkillGrant::getGranted, true);
                if (lock) access.last("FOR UPDATE");
                if (grants.selectOne(access) == null) throw unavailable();
            } else {
                var query = new LambdaQueryWrapper<>(AiTenantSkillVersion.class)
                        .eq(AiTenantSkillVersion::getTenantId, tenant).eq(AiTenantSkillVersion::getSkillRef, raw);
                if (lock) query.last("FOR UPDATE");
                version = local.selectOne(query);
            }
            if (version == null || !raw.equals(version.getSkillRef()) || !("ACTIVE".equals(version.getState())
                    || resume && "DISABLED".equals(version.getState()))) throw unavailable();
            result.add(scoped(ref.startsWith(PLATFORM) ? PLATFORM : PRIVATE, AgentSkillCatalog.published(version)));
        }
        return result;
    }

    private BusinessException unavailable() {
        return new BusinessException("技能不可用、重复或未授权，请核对当前租户的绑定");
    }
}
