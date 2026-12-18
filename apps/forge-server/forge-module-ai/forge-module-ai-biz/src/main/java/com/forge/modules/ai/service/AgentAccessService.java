package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolApprovals;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Candidate;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Document;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Knowledge;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.KnowledgeUpdate;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Policy;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.ToolUpdate;
import com.forge.modules.ai.entity.AiAgentAccess;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiDocument;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 配置租户工具上限与本人知识库。两个写入口使用独立权限、行和版本，互不覆盖。 */
@Service
@RequiredArgsConstructor
public class AgentAccessService {
    private final TenantProperties tenants;
    private final AiAgentAccessMapper access;
    private final AiAgentConfigMapper agents;
    private final AiDocumentMapper documents;
    private final AgentAccessPolicy policy;
    private final AgentToolCatalogService catalog;

    /** 展示部署声明的上限和租户选择。停用工具仍可识别，运行时不会凭白名单启用。 */
    public Policy tools(long agent) {
        long tenant = TenantSkillScope.checkUser(tenants);
        var candidates = catalog.candidates(config(agent));
        var row = policy.find(tenant, agent, 0);
        var codes = policy.codes(row);
        var ceiling = candidates.stream().map(Candidate::code).toList();
        // 与运行时一致，第一次打开授权抽屉时不预选任何外部工具。
        var selected = codes == null ? ceiling.stream().filter(c -> !c.startsWith("mcp_")).toList()
                : codes.stream().filter(ceiling::contains).toList();
        return new Policy(revision(row), candidates, selected, resolve(candidates, selected, policy.approvals(row), false));
    }

    /** 仅允许选择该入口由代码或业务白名单声明的编码，不能借此注册工具。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateTools(long agent, ToolUpdate request) {
        long tenant = TenantSkillScope.checkUser(tenants);
        var candidates = catalog.candidates(config(agent));
        var selected = request.codes();
        if (!candidates.stream().map(Candidate::code).toList().containsAll(selected)) {
            throw new BusinessException("包含该 Agent 未声明的工具");
        }
        var supplied = request.approvals();
        if (supplied != null && !supplied.keySet().equals(new HashSet<>(selected))) {
            throw new BusinessException("审批策略必须与已启用的工具一一对应");
        }
        // 老客户端不能靠省略字段清空每次审批。白名单和策略由同一次版本条件更新提交。
        var settings = resolve(candidates, selected, supplied == null ? policy.approvals(policy.find(tenant, agent, 0))
                : supplied, supplied != null);
        save(tenant, agent, 0, request.revision(), selected, new AgentAccessPolicy.Settings(settings));
    }

    /** 禁用的工具不保留旧策略。写入时拒绝越过平台下限，读取既有数据时按当前工具实现核定。 */
    private Map<String, String> resolve(List<Candidate> candidates, List<String> selected,
                                        Map<String, String> modes, boolean validate) {
        var result = new LinkedHashMap<String, String>();
        for (var candidate : candidates) {
            if (!selected.contains(candidate.code())) continue;
            String mode = modes.get(candidate.code());
            if (validate && (mode == null || !candidate.approvalOptions().contains(mode))) {
                throw new BusinessException("工具审批策略不符合平台限制，请重新打开白名单核对");
            }
            result.put(candidate.code(), ToolApprovals.effective(candidate, mode));
        }
        return result;
    }

    /** 失效、删除的文档不返回名称或编号。 */
    public Knowledge knowledge(long agent) {
        long tenant = TenantSkillScope.checkUser(tenants);
        requireConversation(agent);
        long user = UserContext.getCurrentUserId();
        var row = policy.find(tenant, agent, user);
        var ids = policy.documentIds(row);
        var visible = policy.available(tenant, user, ids).stream().map(this::document).toList();
        var tools = policy.codes(policy.find(tenant, agent, 0));
        return new Knowledge(revision(row), visible, ids.size() - visible.size(),
                tools == null || tools.contains(DocumentSearchTool.CODE));
    }

    /** 按名称搜索最近的 30 篇本人已解析文档，永不加载正文、摘要或附件地址。 */
    public List<Document> search(long agent, String keyword) {
        long tenant = TenantSkillScope.checkUser(tenants);
        requireConversation(agent);
        if (keyword.length() > 100) throw new BusinessException("文件名不能超过 100 个字符");
        return documents.selectList(policy.owned(tenant, UserContext.getCurrentUserId())
                .select(AiDocument::getId, AiDocument::getFileName)
                .like(!keyword.isBlank(), AiDocument::getFileName, keyword.trim())
                .orderByDesc(AiDocument::getUpdateTime, AiDocument::getId).last("LIMIT 30"))
                .stream().map(this::document).toList();
    }

    /** 整组校验后替换，拒绝通过编号探测他人文档或从业务入口绑定个人知识。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateKnowledge(long agent, KnowledgeUpdate request) {
        long tenant = TenantSkillScope.checkUser(tenants);
        requireConversation(agent);
        long user = UserContext.getCurrentUserId();
        var ids = request.documentIds();
        if (ids.size() > 50 || policy.available(tenant, user, ids).size() != ids.size()) {
            throw new BusinessException(404, "所选文档不存在、不可用或重复");
        }
        save(tenant, agent, user, request.revision(), ids, null);
    }

    private Document document(AiDocument doc) {
        return new Document(doc.getId(), doc.getFileName());
    }

    private AiAgentConfig config(long agent) {
        var config = agents.selectById(agent);
        if (config == null) throw new BusinessException(404, "Agent 配置不存在");
        return config;
    }

    private void requireConversation(long agent) {
        if (!AiAgentConfig.MODE_LEGACY.equals(config(agent).getExecutionMode())) {
            throw new BusinessException("业务 Agent 仅使用业务入口授权的资源");
        }
    }

    private int revision(AiAgentAccess row) {
        return row == null ? 0 : row.getRevision();
    }

    /** 首次创建用唯一键消除并发插入，后续只按身份与原版本更新，清空也推进版本。 */
    private void save(long tenant, long agent, long user, int revision, List<?> values, AgentAccessPolicy.Settings settings) {
        if (new HashSet<>(values).size() != values.size()) throw new BusinessException("授权项不能重复");
        var row = new AiAgentAccess();
        row.setTenantId(tenant);
        row.setAgentId(agent);
        row.setUserId(user);
        row.setGrantsJson(AgentJson.write(values));
        if (settings != null) row.setApprovalJson(AgentJson.write(settings));
        row.setRevision(revision + 1);
        if (revision == 0) {
            try {
                if (access.insert(row) == 1) return;
            } catch (DuplicateKeyException conflict) {
                throw stale();
            }
        } else if (access.update(row, new LambdaUpdateWrapper<AiAgentAccess>()
                .eq(AiAgentAccess::getTenantId, tenant).eq(AiAgentAccess::getAgentId, agent)
                .eq(AiAgentAccess::getUserId, user).eq(AiAgentAccess::getRevision, revision)) == 1) {
            return;
        }
        throw stale();
    }

    private BusinessException stale() {
        return new BusinessException(409, "授权已变更，请重新打开后再保存");
    }
}
