package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.task.SequentialAgentTask;
import com.forge.modules.contract.dto.TemplateDtos.AiLongDraftEvent;
import com.forge.modules.contract.dto.TemplateDtos.DraftPreview;
import com.forge.modules.contract.framework.ai.ContractReferenceClauses.Clause;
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
import java.util.Map;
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
    private final ContractReferenceClauses clauseSearch;
    private final Executor executor;

    /** 使用独立的长稿工作池，Agent 每轮继续沿用其现有模型和预算。 */
    public ContractLongDraftService(AgentRuntime runtime, ContractTemplateDraftAgent agent, ContractReferenceClauses clauseSearch,
                                    @Qualifier("agentTaskExecutor") Executor executor) {
        this.runtime = runtime;
        this.agent = agent;
        this.clauseSearch = clauseSearch;
        this.executor = executor;
    }

    /** 在完成当前用户和业务对象的授权后调用。连接关闭后在下一轮开始前停止，全程只返回预览。 */
    public SseEmitter stream(Brief brief, int chapterCount) {
        var userId = UserContext.getCurrentUserId();
        if (userId == null || TenantContextHolder.isIgnore()) {
            throw new BusinessException(403, "缺少有效的合同起草授权");
        }
        Long tenantId = TenantContextHolder.getTenantId();
        var user = new UserContext();
        user.setUserId(userId);
        user.setUsername(UserContext.getCurrentUsername());
        user.setTenantId(tenantId);
        var emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        var closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(error -> closed.set(true));
        try {
            executor.execute(() -> executeStream(brief, chapterCount, user, emitter, closed));
        } catch (RejectedExecutionException saturated) {
            throw new BusinessException(429, "分章起草任务较多，请稍后再试");
        }
        return emitter;
    }

    private void executeStream(Brief brief, int chapterCount, UserContext user,
                               SseEmitter emitter, AtomicBoolean closed) {
        // 授权在请求线程完成。后台只恢复调用身份和租户，避免复用工作线程上一次的上下文。
        TenantContextHolder.clear();
        TenantContextHolder.setTenantId(user.getTenantId());
        UserContext.set(user);
        try {
            Consumer<AiLongDraftEvent> send = event -> send(emitter, closed, event, MediaType.APPLICATION_JSON);
            try {
                var preview = generate(brief, chapterCount, null, send, checkpoint -> {});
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

    /** 继续已落库的长稿，复用已验收章节及变量定义，合并后返回编辑器预览。 */
    public DraftPreview generate(Brief brief, int chapterCount, Checkpoint saved, Consumer<AiLongDraftEvent> progress,
                                 Consumer<Checkpoint> checkpoint) {
        // 首次读取当前版本，断点续跑时只核对原来源权限并沿用已选版本。
        var references = saved == null
                ? brief.references() == null ? clauseSearch.load(brief.categoryId(), brief.requirements()) : brief.references()
                : clauseSearch.restore(brief.categoryId(), saved.references());
        var prepared = brief.withReferences(references);
        Draft outline = saved == null ? generatePhase(prepared.withPhase(new Outline(chapterCount)), progress,
                "OUTLINE", 0, chapterCount, "正在规划合同目录", "合同目录生成失败") : saved.outline();
        var completed = saved == null ? new ArrayList<Draft>() : new ArrayList<>(saved.chapters());
        if (outline.sections().size() != chapterCount || completed.size() > chapterCount) {
            throw new IllegalStateException("合同起草检查点与任务不匹配");
        }
        if (saved == null) checkpoint.accept(new Checkpoint(outline, completed, references));

        var definitions = new LinkedHashMap<String, Variable>();
        outline.fields().forEach(field -> definitions.putIfAbsent(field.key(), field));
        var usedKeys = new HashSet<String>();
        for (int index = 0; index < completed.size(); index++) {
            collectFields(completed.get(index), index, definitions, usedKeys);
        }
        SequentialAgentTask.run(outline.sections(), completed.size(), completed, (index, section, current) -> {
            var chapter = generatePhase(
                    prepared.withPhase(new Chapter(index, outline.name(), outline.sections(), variableContext(definitions.values()))),
                    progress, "CHAPTER", index, chapterCount,
                    "正在起草第 " + (index + 1) + " 章 · " + section.heading(), "第 " + (index + 1) + " 章生成失败");
            collectFields(chapter, index, definitions, usedKeys);
            current.add(chapter);
            return current;
        }, (count, chapters) -> checkpoint.accept(new Checkpoint(outline, chapters, references)));

        var chapters = new ArrayList<ChapterText>();
        for (int index = 0; index < chapterCount; index++) {
            chapters.add(new ChapterText(outline.sections().get(index).heading(), completed.get(index).sections()));
        }
        progress.accept(new AiLongDraftEvent("MERGE", chapterCount, chapterCount, "正在合并完整初稿", null, null));
        return ContractTemplateDraftAgent.renderChapters(outline.name(), chapters, definitions.values());
    }

    /** 只合并正文实际使用的字段。同名字段保留最早已确认的定义。 */
    private static void collectFields(Draft chapter, int index, Map<String, Variable> definitions, Set<String> usedKeys) {
        var references = ContractTemplateDraftAgent.referencedKeys(chapter);
        usedKeys.addAll(references);
        if (usedKeys.size() > MAX_DRAFT_FIELDS) {
            throw new IncompleteDraft(index, "合同长稿的变量数量超过 120 个，请减少变量后重试", null);
        }
        for (var field : chapter.fields()) {
            if (references.contains(field.key())) definitions.putIfAbsent(field.key(), field);
        }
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

    private Draft generatePhase(Brief brief, Consumer<AiLongDraftEvent> progress,
                                String stage, int completed, int total, String message, String failureMessage) {
        progress.accept(new AiLongDraftEvent(stage, completed, total, message, null, null));
        String categoryId = Long.toString(brief.categoryId());
        var outcome = runtime.runOn(agent, categoryId, () -> brief);
        // 仅重试模型已响应但结构或验收失败的阶段，保留此前已经完成的章节。
        if (outcome.status() == AgentOutcome.Status.INVALID_OUTPUT) {
            progress.accept(new AiLongDraftEvent(stage, completed, total, message + "（重新生成）", null, outcome.runId()));
            outcome = runtime.runOn(agent, categoryId, brief::forRetry);
        }
        if (outcome.status() != AgentOutcome.Status.SUCCEEDED || outcome.value() == null) {
            throw new IncompleteDraft(completed, failureMessage, outcome.runId());
        }
        return outcome.value();
    }

    /** 目录、连续完成的章节和参考来源。老任务没有参考条款时仍能续跑。 */
    public record Checkpoint(Draft outline, List<Draft> chapters, List<Clause> references) {
        public Checkpoint {
            chapters = List.copyOf(chapters);
            references = references == null ? List.of() : List.copyOf(references);
        }

        /** 兼容没有参考条款的检查点。 */
        public Checkpoint(Draft outline, List<Draft> chapters) {
            this(outline, chapters, List.of());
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
