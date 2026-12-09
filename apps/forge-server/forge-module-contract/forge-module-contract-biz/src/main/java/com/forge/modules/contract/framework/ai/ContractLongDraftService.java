package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.contract.dto.TemplateDtos.AiLongDraftEvent;
import com.forge.modules.contract.dto.TemplateDtos.DraftPreview;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Brief;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Chapter;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.ChapterText;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Draft;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Outline;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Variable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** 按同一份目录与变量定义组织多轮合同起草，通过 SSE 回传进度和最终预览。 */
@Slf4j
@Service
public class ContractLongDraftService {
    private static final long STREAM_TIMEOUT_MS = Duration.ofMinutes(12).toMillis();
    private static final int MAX_DRAFT_FIELDS = 120;
    private static final int VARIABLE_CONTEXT_LIMIT = 3800;

    private final AgentRuntime runtime;
    private final ContractTemplateDraftAgent agent;
    private final Executor executor;

    /** 使用独立的长稿工作池，Agent 每轮继续沿用其现有模型和预算。 */
    public ContractLongDraftService(AgentRuntime runtime, ContractTemplateDraftAgent agent,
                                    @Qualifier("contractDraftExecutor") Executor executor) {
        this.runtime = runtime;
        this.agent = agent;
        this.executor = executor;
    }

    /** 在完成当前用户和业务对象的授权后调用。连接关闭后在下一轮开始前停止，全程只返回预览。 */
    public SseEmitter stream(Brief brief, int chapterCount) {
        var userId = UserContext.getCurrentUserId();
        if (userId == null || TenantContextHolder.isIgnore()) {
            throw new BusinessException(403, "缺少有效的合同起草授权");
        }
        var scope = agent.spec().scope(userId, TenantContextHolder.getTenantId(), Long.toString(brief.categoryId()));
        var user = new UserContext();
        user.setUserId(userId);
        user.setUsername(UserContext.getCurrentUsername());
        user.setTenantId(scope.tenantId());
        var emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        var closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(error -> closed.set(true));
        try {
            executor.execute(() -> executeStream(brief, chapterCount, user, scope, emitter, closed));
        } catch (RejectedExecutionException saturated) {
            throw new BusinessException(429, "分章起草任务较多，请稍后再试");
        }
        return emitter;
    }

    private void executeStream(Brief brief, int chapterCount, UserContext user, ToolExecutionContext scope,
                               SseEmitter emitter, AtomicBoolean closed) {
        // 授权在请求线程完成。后台只恢复调用身份和租户，避免复用工作线程上一次的上下文。
        TenantContextHolder.clear();
        TenantContextHolder.setTenantId(scope.tenantId());
        UserContext.set(user);
        try {
            Consumer<AiLongDraftEvent> send = event -> send(emitter, closed, event, MediaType.APPLICATION_JSON);
            try {
                var preview = generate(brief, chapterCount, scope, send);
                send.accept(new AiLongDraftEvent("SUCCEEDED", chapterCount, chapterCount, null, preview, null));
            } catch (IncompleteDraft failure) {
                send.accept(new AiLongDraftEvent("FAILED", failure.completed(), chapterCount, failure.getMessage(), null, failure.runId()));
            } catch (CancellationException disconnected) {
                throw disconnected;
            } catch (RuntimeException failure) {
                log.warn("分章起草异常 categoryId={} errorType={}", brief.categoryId(), failure.getClass().getSimpleName());
                send.accept(new AiLongDraftEvent("FAILED", 0, chapterCount, "合同初稿暂未生成，请重试", null, null));
            }
            send(emitter, closed, "[DONE]", MediaType.TEXT_PLAIN);
        } catch (CancellationException disconnected) {
            // 已关闭的连接无法继续推送，当前轮结束后不再启动后续章节。
        } finally {
            UserContext.clear();
            TenantContextHolder.clear();
            if (!closed.getAndSet(true)) emitter.complete();
        }
    }

    private static void send(SseEmitter emitter, AtomicBoolean closed, Object value, MediaType mediaType) {
        if (closed.get()) throw new CancellationException();
        try {
            emitter.send(SseEmitter.event().data(value, mediaType));
        } catch (IOException | IllegalStateException disconnected) {
            throw new CancellationException();
        }
    }

    /** 目录固定标题和次序。逐章收集已使用的字段定义，先出现的定义优先复用。 */
    DraftPreview generate(Brief brief, int chapterCount, ToolExecutionContext scope, Consumer<AiLongDraftEvent> progress) {
        return generate(brief, chapterCount, scope, null, progress, checkpoint -> {});
    }

    /** 继续已落库的长稿。每次模型调用前发出进度，每轮校验成功后提交新的检查点。 */
    public DraftPreview generate(Brief brief, int chapterCount, ToolExecutionContext scope, Checkpoint saved,
                                 Consumer<AiLongDraftEvent> progress, Consumer<Checkpoint> checkpoint) {
        Draft outline;
        var completed = new ArrayList<Draft>();
        if (saved == null) {
            outline = generatePhase(brief.withPhase(new Outline(chapterCount)), scope, progress,
                    "OUTLINE", 0, chapterCount, "正在规划合同目录", "合同目录生成失败");
            checkpoint.accept(new Checkpoint(outline, completed));
        } else {
            outline = saved.outline();
            completed.addAll(saved.chapters());
            if (outline.sections().size() != chapterCount || completed.size() > chapterCount) {
                throw new IllegalStateException("合同起草检查点与任务不匹配");
            }
        }
        var definitions = new LinkedHashMap<String, Variable>();
        outline.fields().forEach(field -> definitions.putIfAbsent(field.key(), field));
        var usedKeys = new HashSet<String>();
        var chapters = new ArrayList<ChapterText>();
        for (var section : outline.sections()) {
            int index = chapters.size();
            boolean resumed = index < completed.size();
            Draft chapter = resumed ? completed.get(index) : generatePhase(
                    brief.withPhase(new Chapter(index, outline.name(), outline.sections(), variableContext(definitions.values()))),
                    scope, progress, "CHAPTER", index, chapterCount,
                    "正在起草第 " + (index + 1) + " 章 · " + section.heading(), "第 " + (index + 1) + " 章生成失败");
            Set<String> references = ContractTemplateDraftAgent.referencedKeys(chapter);
            usedKeys.addAll(references);
            if (usedKeys.size() > MAX_DRAFT_FIELDS) {
                throw new IncompleteDraft(index, "合同长稿的变量数量超过 120 个，请减少变量后重试", null);
            }
            for (var field : chapter.fields()) {
                if (references.contains(field.key())) definitions.putIfAbsent(field.key(), field);
            }
            chapters.add(new ChapterText(section.heading(), chapter.sections()));
            if (!resumed) {
                completed.add(chapter);
                checkpoint.accept(new Checkpoint(outline, completed));
            }
        }
        progress.accept(new AiLongDraftEvent("MERGE", chapterCount, chapterCount, "正在合并完整初稿", null, null));
        return ContractTemplateDraftAgent.renderChapters(outline.name(), chapters, definitions.values());
    }

    /** 公共变量优先，限制传入模型的上下文长度。完整字段定义始终在服务端合并。 */
    private static List<Variable> variableContext(Iterable<Variable> fields) {
        var context = new ArrayList<Variable>();
        int chars = 0;
        for (var field : fields) {
            chars += field.key().length() + field.label().length() + 20;
            if (chars > VARIABLE_CONTEXT_LIMIT) break;
            context.add(field);
        }
        return context;
    }

    private Draft generatePhase(Brief brief, ToolExecutionContext scope, Consumer<AiLongDraftEvent> progress,
                                String stage, int completed, int total, String message, String failureMessage) {
        progress.accept(new AiLongDraftEvent(stage, completed, total, message, null, null));
        var outcome = runtime.run(agent, scope, brief);
        // 仅重试模型已响应但结构或验收失败的阶段，保留此前已经完成的章节。
        if (outcome.status() == AgentOutcome.Status.INVALID_OUTPUT) {
            progress.accept(new AiLongDraftEvent(stage, completed, total, message + "（重新生成）", null, outcome.runId()));
            outcome = runtime.run(agent, scope, brief.forRetry());
        }
        if (outcome.status() != AgentOutcome.Status.SUCCEEDED || outcome.value() == null) {
            throw new IncompleteDraft(completed, failureMessage, outcome.runId());
        }
        return outcome.value();
    }

    /** 已验收的目录和连续完成的章节。第一份检查点可以只有目录。 */
    public record Checkpoint(Draft outline, List<Draft> chapters) {
        public Checkpoint {
            chapters = List.copyOf(chapters);
        }
    }

    /** 记录可以安全公开的失败阶段和单轮运行 ID。 */
    public static final class IncompleteDraft extends RuntimeException {
        private final int completed;
        private final Long runId;

        private IncompleteDraft(int completed, String message, Long runId) {
            super(message);
            this.completed = completed;
            this.runId = runId;
        }

        /** 失败前已完成验收的章节数。 */
        public int completed() { return completed; }

        /** 可供管理员定位的模型运行 ID，非模型拒绝时可以为空。 */
        public Long runId() { return runId; }
    }
}
