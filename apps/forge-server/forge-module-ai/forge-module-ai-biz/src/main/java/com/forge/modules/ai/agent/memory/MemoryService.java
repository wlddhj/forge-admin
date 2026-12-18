package com.forge.modules.ai.agent.memory;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.MemoryDtos.Activity;
import com.forge.modules.ai.dto.agent.MemoryDtos.ChatTurn;
import com.forge.modules.ai.dto.agent.MemoryDtos.Entry;
import com.forge.modules.ai.dto.agent.MemoryDtos.Save;
import com.forge.modules.ai.dto.agent.MemoryDtos.Setting;
import com.forge.modules.ai.dto.agent.MemoryDtos.Suggestion;
import com.forge.modules.ai.dto.agent.MemoryDtos.Toggle;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiMemory;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiMemoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;

/** 记忆的同意、纠错与删除。个人归属始终按当前账号检查，管理身份不豁免。 */
@Service
@RequiredArgsConstructor
public class MemoryService {
    static final String PERSONAL = "PERSONAL";
    static final String TENANT = "TENANT";
    static final String USE = "ai:memory:use";
    private final TenantProperties tenants;
    private final AiMemoryMapper memories;
    private final AiAgentRunMapper runs;
    private final PreferenceExtractor extractor;

    static boolean permitted(String permission) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }

    private long tenant() {
        if (!permitted(USE)) throw new BusinessException(403, "缺少长期记忆权限");
        return TenantSkillScope.checkUser(tenants);
    }

    /** 开关只影响当前用户在当前租户的召回，关闭后仍可管理已确认的条目。 */
    public Setting setting() {
        return Objects.requireNonNullElse(memories.setting(tenant(), UserContext.getCurrentUserId()), new Setting(false, 0));
    }

    /** 开关版本和同意记录同事务提交。重复使用旧版本不能覆盖另一页面做出的退出决定。 */
    @Transactional(rollbackFor = Exception.class)
    public Setting toggle(Toggle input) {
        long tenant = tenant();
        long user = UserContext.getCurrentUserId();
        // 版本 0 只尝试创建，保持映射命令与 SQL 类型一致，避免数据权限拦截器将插入当作更新。
        int rows = input.revision() == 0
                ? memories.insertSetting(tenant, user, input.enabled())
                : memories.updateSetting(tenant, user, input.enabled(), input.revision());
        changed(rows);
        var current = new Setting(input.enabled(), input.revision() + 1);
        memories.logAction(tenant, user, current.enabled() ? "ENABLE" : "DISABLE", null, current.revision(), null, null);
        return current;
    }

    private LambdaQueryWrapper<AiMemory> visible(long tenant, String scope) {
        if (!PERSONAL.equals(scope) && !TENANT.equals(scope)) throw new BusinessException("未知的记忆范围");
        return new LambdaQueryWrapper<AiMemory>().eq(AiMemory::getTenantId, tenant)
                .eq(AiMemory::getScopeType, scope)
                .eq(PERSONAL.equals(scope), AiMemory::getUserId, UserContext.getCurrentUserId());
    }

    /** 管理页只返回本人的偏好或当前租户已发布的事实，不返回发布人的身份。 */
    public PageResult<Entry> list(String scope, long page, long size) {
        var filter = visible(tenant(), scope).orderByDesc(AiMemory::getUpdateTime, AiMemory::getId);
        var result = memories.selectPage(new Page<>(page, size), filter);
        var now = LocalDateTime.now();
        return PageResult.of(result.getRecords().stream().map(row -> new Entry(row.getId(), row.getScopeType(),
                row.getKeyword(), row.getContent(), row.getSourceRunId(), row.getSourceReplyId(), row.getExpireTime(),
                !row.getExpireTime().isAfter(now), row.getRevision(), row.getUpdateTime())).toList(),
                result.getTotal(), page, size);
    }

    /** 历史按操作账号隔离，只含版本和来源编号。 */
    public PageResult<Activity> history(long page, long size) {
        var result = memories.history(new Page<>(page, size), tenant(), UserContext.getCurrentUserId());
        return PageResult.of(result.getRecords(), result.getTotal(), page, size);
    }

    private void requireWrite(String scope) {
        if (TENANT.equals(scope) && !permitted("ai:memory:publish")) throw new BusinessException(403, "缺少租户事实发布权限");
        if (!TENANT.equals(scope) && !PERSONAL.equals(scope)) throw new BusinessException("未知的记忆范围");
    }

    private AiMemory owned(long tenant, String scope, long id, int revision) {
        var row = memories.selectOne(visible(tenant, scope).eq(AiMemory::getId, id));
        if (row == null) throw new BusinessException(404, "记忆条目不存在");
        if (row.getRevision() != revision) throw conflict();
        return row;
    }

    /** 生成和确认各自核查来源，防止跨账号或跨租户引用，也排除自动任务和已删除的运行。 */
    private LambdaQueryWrapper<AiAgentRun> source(long tenant, long user, long runId) {
        return new LambdaQueryWrapper<AiAgentRun>()
                .eq(AiAgentRun::getTenantId, tenant).eq(AiAgentRun::getUserId, user)
                .eq(AiAgentRun::getId, runId).eq(AiAgentRun::getTriggerType, "CONVERSATION")
                .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_SUCCEEDED);
    }

    /** 仅取用户点选的这轮问答，模型调用不持有业务事务，不读历史记忆或其他轮次。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Suggestion suggest(long runId) {
        long tenant = tenant();
        if (!permitted("ai:agent:run")) throw new BusinessException(403, "缺少对话运行权限");
        var run = runs.selectOne(source(tenant, UserContext.getCurrentUserId(), runId)
                .select(AiAgentRun::getInputSummary, AiAgentRun::getFinalAnswer));
        if (run == null) throw new BusinessException(404, "来源运行不可用");
        return extractor.extract(run.getInputSummary(), run.getFinalAnswer());
    }

    /** 提取与保存各自复核普通对话的权限和问答归属。无法定位原问题时，不借用前一条消息。 */
    private ChatTurn requireOwnedChatTurn(long tenant, long user, long replyId) {
        if (!permitted("ai:chat:query") || !permitted("ai:chat:create")) {
            throw new BusinessException(403, "需要普通对话查询和发送权限");
        }
        var turn = memories.ownedChatTurn(tenant, user, replyId);
        if (turn == null || turn.question().isBlank() || turn.answer().isBlank()) {
            throw new BusinessException(404, "来源回复不可用");
        }
        return turn;
    }

    /** 只提取当前回复对应的问答。生成建议不写记忆，模型调用不占用业务事务。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Suggestion suggestReply(long replyId) {
        var turn = requireOwnedChatTurn(tenant(), UserContext.getCurrentUserId(), replyId);
        return extractor.extract(turn.question(), turn.answer());
    }

    /** 手动录入无来源。仅新建个人偏好可关联一种来源，纠错不能替换已确认的来源。 */
    private void validateSource(long tenant, long user, String scope, Long id, Save input) {
        Long run = input.sourceRunId();
        Long reply = input.sourceReplyId();
        if (run == null && reply == null) return;
        if (id != null || !PERSONAL.equals(scope) || (run != null && reply != null)) {
            throw new BusinessException("仅新增个人偏好时可关联一条来源");
        }
        if (reply != null) {
            requireOwnedChatTurn(tenant, user, reply);
        } else if (!permitted("ai:agent:run") || !runs.exists(source(tenant, user, run))) {
            throw new BusinessException(404, "来源运行不可用");
        }
    }

    /** 新建需明确确认，纠错重新计算有效期。权限和来源都从可信坐标核对，禁止偏好直接转为共享事实。 */
    @Transactional(rollbackFor = Exception.class)
    public Long save(String scope, Long id, Save input) {
        long tenant = tenant();
        long user = UserContext.getCurrentUserId();
        requireWrite(scope);
        if (!Boolean.TRUE.equals(input.confirmed())) throw new BusinessException("请先确认记忆与可见范围");
        String keyword = Objects.toString(input.keyword(), "").strip();
        if (TENANT.equals(scope) && keyword.isBlank()) throw new BusinessException("租户事实必须填写触发词");
        validateSource(tenant, user, scope, id, input);
        var row = id == null ? new AiMemory() : owned(tenant, scope, id, input.revision());
        row.setContent(input.content().strip());
        row.setKeyword(keyword);
        row.setExpireTime(LocalDateTime.now().plusDays(input.validDays()).withNano(0));
        row.setRevision(input.revision() + 1);
        if (id == null) {
            if (input.revision() != 0) throw conflict();
            row.setTenantId(tenant);
            row.setUserId(user);
            row.setScopeType(scope);
            row.setSourceRunId(input.sourceRunId());
            row.setSourceReplyId(input.sourceReplyId());
            changed(memories.insert(row));
        } else {
            changed(memories.update(null, new LambdaUpdateWrapper<AiMemory>()
                    .eq(AiMemory::getId, id).eq(AiMemory::getTenantId, tenant).eq(AiMemory::getUserId, row.getUserId())
                    .eq(AiMemory::getScopeType, scope).eq(AiMemory::getRevision, input.revision())
                    .set(AiMemory::getContent, row.getContent()).set(AiMemory::getKeyword, keyword)
                    .set(AiMemory::getExpireTime, row.getExpireTime()).set(AiMemory::getRevision, row.getRevision())));
        }
        memories.logAction(tenant, user, id == null ? "CONFIRM" : "CORRECT", row, null,
                row.getSourceRunId(), row.getSourceReplyId());
        return row.getId();
    }

    /** 按原版本撤回条目。清除正文及来源，仅保留无正文的操作历史。 */
    @Transactional(rollbackFor = Exception.class)
    public void remove(String scope, long id, int revision) {
        long tenant = tenant();
        requireWrite(scope);
        var row = owned(tenant, scope, id, revision);
        changed(memories.erase(row));
        memories.logAction(tenant, UserContext.getCurrentUserId(), "REMOVE", row, null, null, null);
    }

    private static void changed(int rows) {
        if (rows != 1) throw conflict();
    }

    private static BusinessException conflict() {
        return new BusinessException(409, "记忆或设置已变更，请刷新后再操作");
    }
}
