package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.api.agent.BotTemplate.ListOption;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Rules;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Save;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Source;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Summary;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiBotTemplateDraft;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiBotTemplateDraftMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 仅维护当前租户的只读巡检设计稿。没有进入可执行目录、写入 Agent 配置或提交任务的路径。 */
@Service
@RequiredArgsConstructor
public class BotTemplateDraftService {
    private final BotAccess access;
    private final AiAgentConfigMapper configs;
    private final AiBotTemplateDraftMapper drafts;

    /** 先过滤可读来源再计数，列表只投影基本信息，避免加载分析正文。 */
    @Transactional(readOnly = true)
    public BotTemplateDrafts.Page list(String keyword, int page, int size) {
        var scope = scope();
        if (scope.sources().isEmpty()) return new BotTemplateDrafts.Page(List.of(), List.of(), 0);
        var query = scope.query().select(AiBotTemplateDraft::getId, AiBotTemplateDraft::getTemplateName,
                        AiBotTemplateDraft::getDescription, AiBotTemplateDraft::getSourceCode,
                        AiBotTemplateDraft::getRevision, AiBotTemplateDraft::getUpdateTime)
                .apply(!keyword.isBlank(), "LOCATE({0}, template_name) > 0", keyword.strip())
                .orderByDesc(AiBotTemplateDraft::getUpdateTime, AiBotTemplateDraft::getId);
        var result = drafts.selectPage(new Page<>(page, size), query);
        var rows = result.getRecords().stream().map(r -> new Summary(r.getId(), r.getTemplateName(),
                r.getDescription(), r.getSourceCode(), r.getRevision(), r.getUpdateTime())).toList();
        return new BotTemplateDrafts.Page(scope.sources(), rows, result.getTotal());
    }

    /** 编辑、详情、复制都重新检查租户和读取权限，不能通过历史编号获取已失权的正文。 */
    public Save detail(long id) {
        var scope = scope();
        var row = require(scope, id);
        try {
            var rules = AgentJson.readCommand(row.getRulesJson(), Rules.class);
            return new Save(row.getTemplateName(), row.getDescription(), row.getSourceCode(), rules, row.getRevision());
        } catch (JacksonException invalid) {
            throw new BusinessException(409, "草稿内容不可用，请重新核对模板配置");
        }
    }

    /** 新建或另存时仅接收版本 0。编辑须能读取原来源和新来源，最终写入以原修订号为条件。 */
    @Transactional(rollbackFor = Exception.class)
    public long save(Long id, Save input) {
        var scope = scope();
        if (id == null) {
            if (input.revision() != 0) throw conflict();
        } else if (!require(scope, id).getRevision().equals(input.revision())) {
            throw conflict();
        }
        var source = scope.sources().stream().filter(s -> s.code().equals(input.sourceCode())).findFirst()
                .orElseThrow(() -> new BusinessException(403, "数据来源不可用，请检查部署和当前权限"));
        var row = new AiBotTemplateDraft();
        row.setTemplateName(text(input.name()));
        row.setDescription(text(input.description()));
        row.setSourceCode(source.code());
        row.setRulesJson(AgentJson.write(normalize(source, input.rules())));
        row.setRevision(input.revision() + 1);
        try {
            if (id == null) {
                row.setTenantId(scope.tenant());
                drafts.insert(row);
                return row.getId();
            }
            if (drafts.update(row, expected(scope, id, input.revision())) != 1) throw conflict();
            return id;
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "当前租户已有同名草稿，请更换模板名称");
        }
    }

    /** 删除只影响草稿，墓碑使用主键，避免同名草稿多次重建后撞唯一索引。 */
    @Transactional(rollbackFor = Exception.class)
    public void remove(long id, int revision) {
        var scope = scope();
        require(scope, id);
        if (drafts.update(new AiBotTemplateDraft(), expected(scope, id, revision)
                .set(AiBotTemplateDraft::getDeleted, id)) != 1) throw conflict();
    }

    private LambdaUpdateWrapper<AiBotTemplateDraft> expected(Scope scope, long id, int revision) {
        return new LambdaUpdateWrapper<AiBotTemplateDraft>().eq(AiBotTemplateDraft::getTenantId, scope.tenant())
                .eq(AiBotTemplateDraft::getId, id).eq(AiBotTemplateDraft::getRevision, revision);
    }

    private AiBotTemplateDraft require(Scope scope, long id) {
        var row = scope.sources().isEmpty() ? null : drafts.selectOne(scope.query().eq(AiBotTemplateDraft::getId, id));
        if (row == null) throw new BusinessException(404, "模板草稿不存在或已不可见");
        return row;
    }

    private record Scope(long tenant, List<Source> sources) {
        LambdaQueryWrapper<AiBotTemplateDraft> query() {
            return new LambdaQueryWrapper<AiBotTemplateDraft>().eq(AiBotTemplateDraft::getTenantId, tenant)
                    .in(AiBotTemplateDraft::getSourceCode, sources.stream().map(Source::code).toList());
        }
    }

    /** 复用现有本地工具白名单与 MCP 管理资格。只加载已启用的能力声明，绝不读取业务数据或远程授权凭据。 */
    private Scope scope() {
        var tenant = access.tenant();
        var templates = access.templates().stream()
                .filter(t -> access.executor(t.code()).template().draftProfile() != null).toList();
        if (templates.isEmpty()) return new Scope(tenant, List.of());
        var enabled = configs.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                        .select(AiAgentConfig::getId, AiAgentConfig::getAgentCode)
                        .in(AiAgentConfig::getAgentCode, templates.stream().map(t -> t.code()).toList())
                        .eq(AiAgentConfig::getExecutionMode, AiAgentConfig.MODE_BUSINESS).eq(AiAgentConfig::getStatus, 1))
                .stream().collect(Collectors.toMap(AiAgentConfig::getAgentCode, Function.identity()));
        var sources = new ArrayList<Source>();
        for (var t : templates) {
            var config = enabled.get(t.code());
            var executor = access.executor(t.code());
            if (config == null || !executor.canOpen(tenant, config.getId())) continue;
            var profile = executor.template().draftProfile();
            var names = profile.lists().stream().map(ListOption::code).toList();
            if (t.capabilities().serviceIdentity()
                    ? profile.maxRank() != 0 || names.isEmpty() || !t.supportedTools().containsAll(names)
                    : profile.maxRank() < 1 || !names.isEmpty()) continue;
            sources.add(new Source(t.code(), t.toolName(), profile));
        }
        return new Scope(tenant, List.copyOf(sources));
    }

    /** 排名和外部列表互斥，不丢弃任何越界参数，也不把表单值解释成工具或查询表达式。 */
    private Rules normalize(Source source, Rules rules) {
        var profile = source.profile();
        var tools = rules.tools();
        if (profile.maxRank() > 0) {
            if (rules.topN() == null || rules.topN() < 1 || rules.topN() > profile.maxRank() || !tools.isEmpty()) {
                throw new BusinessException(400, "请核对排名范围，本地统计不能选择外部列表");
            }
            if ((rules.attention() == null) != (rules.critical() == null)
                    || rules.attention() != null && rules.attention() >= rules.critical()) {
                throw new BusinessException(400, "请同时设置两个阈值，严重阈值须高于关注阈值");
            }
        } else {
            var allowed = profile.lists().stream().map(ListOption::code).toList();
            if (rules.topN() != null || rules.attention() != null || rules.critical() != null || tools.isEmpty()
                    || tools.size() != new HashSet<>(tools).size() || !allowed.containsAll(tools)) {
                throw new BusinessException(400, "请选择不重复的授权范围内列表，抽样不支持排名和数量阈值");
            }
        }
        if (!rules.overview() && !rules.details() && !rules.advice()) {
            throw new BusinessException(400, "请至少选择一个输出栏目");
        }
        return new Rules(rules.topN(), rules.attention(), rules.critical(), List.copyOf(tools),
                text(rules.focus()), text(rules.title()), rules.overview(), rules.details(), rules.advice());
    }

    // 文案始终是纯文本。拦截明显误填的脚本、外部地址和查询语句，数据访问边界由上面的结构化参数白名单决定。
    private static final Pattern COMMAND = Pattern.compile(
            "(?is)(?:[a-z][a-z0-9+.-]{0,15}://|javascript:|<\\s*script\\b|\\bselect\\s+.{1,500}?\\s+from\\b"
                    + "|\\b(?:delete\\s+from|insert\\s+into|drop\\s+table|update\\s+\\w+\\s+set)\\b|[\\p{Cc}&&[^\\r\\n\\t]])");

    private String text(String value) {
        if (COMMAND.matcher(value).find()) throw new BusinessException(400, "仅支持纯文本，请勿填写地址、脚本或 SQL");
        return value.strip();
    }

    private BusinessException conflict() {
        return new BusinessException(409, "草稿已变更，请刷新后重新操作");
    }
}
