package com.forge.modules.ai.agent.task;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.dto.agent.TaskCenter.Access;
import com.forge.modules.ai.dto.agent.TaskCenter.Query;
import com.forge.modules.ai.dto.agent.TaskCenter.Row;
import com.forge.modules.ai.dto.agent.TaskCenter.Source;
import com.forge.modules.ai.dto.agent.TaskDetail.Actions;
import com.forge.modules.ai.dto.agent.TaskDetail.Anchor;
import com.forge.modules.ai.dto.agent.TaskDetail.Attempt;
import com.forge.modules.ai.dto.agent.TaskDetail.Event;
import com.forge.modules.ai.dto.agent.TaskDetail.Snapshot;
import com.forge.modules.ai.mapper.TaskCenterMapper;
import com.forge.modules.ai.mapper.TaskDetailMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/** 每次详情与补读均按当前身份从原表定位，不信任客户端传来的游标、运行关系或动作。 */
@Service
@RequiredArgsConstructor
public class TaskDetailService {
    private static final int WINDOW = 100;
    private final TaskCenterService center;
    private final TaskCenterMapper tasks;
    private final TaskDetailMapper details;
    private final BotAccess bots;
    private final BusinessAiEntryPolicy businessAi;

    /** 在同一只读快照内解析授权、心跳、关联尝试和事件，授权失效视同目标不存在。 */
    @Transactional(readOnly = true)
    public Snapshot read(Source source, long id, String after) {
        var query = new Query();
        query.setSource(Objects.requireNonNull(source));
        var access = center.access(query, id);
        var reader = access.reader();
        var row = tasks.locate(access, query, id);
        if (row == null) throw new BusinessException(404, "任务不存在或已无权查看");
        var anchor = details.anchor(reader, row);
        if (anchor == null) throw new BusinessException(404, "任务不存在或已无权查看");
        List<Attempt> attempts = source == Source.JOB || source == Source.BOT
                ? details.attempts(reader, row) : List.of();
        List<Long> runs = row.runId() == null ? List.of()
                : source == Source.TASK ? details.children(reader, row) : List.of(row.runId());
        var history = details.events(reader, row, anchor, WINDOW + 1);
        var window = history.subList(0, Math.min(history.size(), WINDOW)).reversed();
        var actions = actions(source, access, row, anchor, attempts);
        return replay(center.present(row), anchor, attempts, runs, actions, window, history.size() > WINDOW, after);
    }

    /**
     * 事件主键按分配顺序递增，跨表事务的提交顺序可能相反。除了末条序号还校验可见前缀，
     * 遇到迟提交、权限收窄或历史滚出窗口时整体替换，避免漏掉小序号或保留旧权限下的步骤。
     * 指纹只用于识别缓存是否过期，不作为授权依据。
     */
    private Snapshot replay(Row row, Anchor anchor, List<Attempt> attempts, List<Long> runs, Actions actions,
                            List<Event> events, boolean truncated, String after) {
        int fingerprint = Objects.hash(row.source(), row.recordId(), row.runId());
        int start = -1;
        String cursor = "0";
        for (int i = 0; i < events.size(); i++) {
            var sequence = events.get(i).sequence();
            fingerprint = 31 * fingerprint + sequence.hashCode();
            cursor = sequence + "." + Integer.toHexString(fingerprint);
            if (cursor.equals(after)) start = i + 1;
        }
        return new Snapshot(row, cursor, start < 0, truncated,
                List.copyOf(events.subList(Math.max(0, start), events.size())),
                anchor.heartbeatAt(), row.runId() != null && "RUNNING".equals(row.state()) ? anchor.currentStep() : null,
                attempts, runs, actions);
    }

    /** 只给出原接口可受理的操作。移交后由待办独占处理权，即使关联运行失败也不能重试原调度。 */
    private Actions actions(Source source, Access access, Row row, Anchor anchor, List<Attempt> attempts) {
        var permissions = access.permissions();
        boolean manage = switch (source) {
            case TASK -> true;
            case JOB -> permissions.contains("ai:agent:job:run");
            case BOT -> permissions.contains("ai:bot:run");
            default -> false;
        };
        boolean cancel = manage && ("QUEUED".equals(anchor.originalState()) || "RUNNING".equals(anchor.originalState()))
                && (source != Source.JOB || anchor.runId() == null || "RUNNING".equals(anchor.runState()));
        // 岗位的管理权仅够取消在途结果。重试和草稿还依赖当前业务数据与工具授权。
        boolean useBot = source == Source.BOT && manage && permissions.contains("ai:agent:run")
                && ("FAILED".equals(row.state()) || "SUCCEEDED".equals(row.state())) && bots.canUse(row.targetId(), row.recordId());
        boolean retry = manage && "FAILED".equals(anchor.originalState())
                && (source != Source.BOT || useBot)
                && (source != Source.TASK || !center.isBusinessTask(row.taskType()) || businessAi.enabled())
                && (source == Source.TASK || !attempts.isEmpty() && attempts.getLast().recordId() == row.recordId());
        Long todo = null;
        if ("WAITING_APPROVAL".equals(row.state()) && anchor.runId() != null) {
            if (source == Source.TODO) {
                if ("PENDING".equals(anchor.originalState())) todo = row.recordId();
            } else {
                todo = tasks.pendingTodo(access, anchor.runId());
            }
        }
        return new Actions(cancel, retry, useBot && "SUCCEEDED".equals(row.state()), todo,
                retry ? anchor.revision() : null);
    }
}
