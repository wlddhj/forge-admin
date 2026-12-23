package com.forge.modules.ai.controller.admin;

import com.forge.common.exception.BusinessException;
import com.forge.common.response.Result;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.lifecycle.AgentDataCleanupService;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentChatSources;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import com.forge.modules.ai.dto.response.AgentSkillsResponse;
import com.forge.modules.ai.dto.response.CleanupResultResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.service.AgentChatSourceService;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.ai.service.AiAgentRunService;
import jakarta.servlet.http.HttpServletResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI Agent 编排控制器：配置 / 运行历史 / 人工待办 / 对话流式执行
 */
@Slf4j
@Tag(name = "AI Agent编排")
@RestController
@RequestMapping("/ai/agent")
@RequiredArgsConstructor
public class AiAgentController {

    private final AiAgentConfigService agentConfigService;
    private final AiAgentRunService agentRunService;
    private final com.forge.modules.ai.service.AiAgentTeamService teamService;
    private final AgentGraphRunner graphRunner;
    private final ObjectMapper objectMapper;
    private final AgentDataCleanupService dataCleanupService;
    private final reactor.core.scheduler.Scheduler agentScheduler;
    private final AgentChatSourceService sources;

    /**
     * 手动触发运行数据清理（按 sys_config 保留期，物理删除且不可恢复）
     */
    @Operation(summary = "手动清理运行数据")
    @PostMapping("/data-lifecycle/clean")
    @PreAuthorize("hasAuthority('ai:agent:data-clean')")
    @OperationLog(title = "Agent运行数据清理", businessType = OperationLog.BusinessType.CLEAN)
    public Result<CleanupResultResponse> cleanData() {
        return Result.success(dataCleanupService.cleanupAll());
    }

    // ========== 配置 ==========

    @Operation(summary = "Agent 配置列表")
    @GetMapping("/config/list")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<List<AiAgentConfig>> listConfigs(@RequestParam(required = false) Integer status) {
        return Result.success(status != null && status == 1
                ? agentConfigService.listEnabled()
                : agentConfigService.listAll());
    }

    /** 更新共享配置。编辑预览可传 expectedRevision 防止覆盖并发修改，多租户部署仍校验平台身份。 */
    @Operation(summary = "更新全局 Agent 配置")
    @PutMapping("/config/{id}")
    @PreAuthorize("hasAuthority('ai:agent:config')")
    @OperationLog(title = "AI Agent配置", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> updateConfig(@PathVariable Long id, @RequestBody AiAgentConfig config,
                                     @RequestParam(required = false) String expectedRevision) {
        agentConfigService.update(id, config, expectedRevision);
        return Result.success();
    }

    /** 返回单 Agent 当前绑定及内置和平台技能目录。平台正文另需技能查询权限。 */
    @Operation(summary = "查询 Agent 技能绑定与目录")
    @GetMapping("/config/{id}/skills")
    @PreAuthorize("hasAuthority('ai:agent:config')")
    public Result<AgentSkillsResponse> getSkills(@PathVariable Long id) {
        return Result.success(agentConfigService.getSkills(id));
    }

    /** 全量替换有序技能版本。提交时校验原绑定，空数组表示解除全部绑定。 */
    @Operation(summary = "更新 Agent 技能绑定")
    @PutMapping("/config/{id}/skills")
    @PreAuthorize("hasAuthority('ai:agent:config')")
    @OperationLog(title = "AI Agent技能绑定", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> updateSkills(@PathVariable Long id, @Valid @RequestBody AgentSkillUpdateRequest request) {
        agentConfigService.updateSkills(id, request);
        return Result.success();
    }

    // ========== 运行历史 ==========

    @Operation(summary = "运行记录分页")
    @GetMapping("/run/list")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<Map<String, Object>> pageRuns(@RequestParam(required = false) Long agentId,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(required = false) String triggerType,
                                                @RequestParam(required = false) Long conversationId,
                                                @RequestParam(defaultValue = "1") int pageNum,
                                                @RequestParam(defaultValue = "10") int pageSize) {
        return Result.success(agentRunService.pageRuns(agentId, status, triggerType, conversationId, pageNum, pageSize));
    }

    @Operation(summary = "Agent 会话列表（按会话分组的运行记录）")
    @GetMapping("/conversations")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<List<com.forge.modules.ai.dto.response.AgentConversationResponse>> listConversations() {
        return Result.success(agentRunService.listConversations());
    }

    @Operation(summary = "删除 Agent 会话（含其运行记录）")
    @DeleteMapping("/conversation/{id}")
    @PreAuthorize("hasAuthority('ai:chat:delete')")
    @OperationLog(title = "AI Agent会话", businessType = OperationLog.BusinessType.DELETE)
    public Result<Void> deleteConversation(@PathVariable Long id) {
        agentRunService.deleteConversation(id);
        return Result.success();
    }

    @Operation(summary = "运行步骤明细")
    @GetMapping("/run/{id}/steps")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<List<AiAgentRunStep>> getSteps(@PathVariable Long id) {
        return Result.success(agentRunService.getSteps(id));
    }

    /** 只读补录本人对话的公开步骤字段，供断线恢复和按需展开历史使用。 */
    @Operation(summary = "本人 Agent 对话执行过程")
    @GetMapping("/run/{id}/progress")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<List<AgentProgressFrame>> getChatProgress(@PathVariable Long id) {
        return Result.success(agentRunService.getChatProgress(id));
    }

    /** 仅按原编号读取本人对话的来源。每次重新核验当前角色与资源，不缓存授权结果。 */
    @Operation(summary = "查看本人 Agent 对话来源与重试资格")
    @GetMapping("/run/{id}/sources")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<AgentChatSources> sources(@PathVariable Long id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(sources.read(id));
    }

    @Operation(summary = "运行详情（含最终回答）")
    @GetMapping("/run/{id}")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<AiAgentRun> getRun(@PathVariable Long id) {
        return Result.success(agentRunService.getRun(id));
    }

    // ========== 人工待办 ==========

    /** 通知面板仅提示本人当前租户有明确指派的未办事项，不加载内容或旧版公共候选。 */
    @GetMapping("/todo/assigned-pending")
    @PreAuthorize("isAuthenticated()")
    public Result<Boolean> assignedPending() {
        return Result.success(!agentRunService.pageMyPendingTodoSummaries(1).getRecords().isEmpty());
    }

    /** todoId 可从任务中心定位原待办，只能缩小当前用户有权查看的范围。 */
    @Operation(summary = "待办分页")
    @GetMapping("/todo/list")
    @PreAuthorize("isAuthenticated()")
    public Result<Map<String, Object>> pageTodos(@RequestParam(required = false) String status,
                                                 @RequestParam(defaultValue = "1") int pageNum,
                                                 @RequestParam(defaultValue = "10") int pageSize,
                                                 @RequestParam(defaultValue = "false") boolean assignedOnly,
                                                 @RequestParam(required = false) Long todoId) {
        return Result.success(agentRunService.pageTodos(status, pageNum, pageSize, assignedOnly, todoId));
    }

    @Operation(summary = "待办审批通过")
    @PostMapping("/todo/{id}/approve")
    @PreAuthorize("isAuthenticated()")
    @OperationLog(title = "AI Agent待办审批", businessType = OperationLog.BusinessType.UPDATE)
    public Result<AiAgentRun> approve(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return Result.success(agentRunService.handleTodo(id, true, body == null ? null : body.get("comment")));
    }

    @Operation(summary = "待办驳回")
    @PostMapping("/todo/{id}/reject")
    @PreAuthorize("isAuthenticated()")
    @OperationLog(title = "AI Agent待办驳回", businessType = OperationLog.BusinessType.UPDATE)
    public Result<AiAgentRun> reject(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return Result.success(agentRunService.handleTodo(id, false, body == null ? null : body.get("comment")));
    }

    // ========== 对话流式执行 ==========

    /** 开始一次对话。SSE 仅订阅原运行，连接中断后执行仍由服务端收尾，客户端按运行编号补读。 */
    @Operation(summary = "Agent 对话（SSE 流式，步骤事件 + 最终回答）")
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('ai:agent:run')")
    public SseEmitter chatStream(@Valid @RequestBody AgentChatRequest request, HttpServletResponse response) {
        return startChat(request, response, null);
    }

    /** 用户核对文本和影响后重新发起一轮。独立权限入口，审计不记录问题正文或 SSE 响应。 */
    @Operation(summary = "确认重试本人已结束的异常对话")
    @PostMapping(value = "/chat/retry", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run')")
    @OperationLog(title = "AI Agent 对话重试", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public SseEmitter retry(@Valid @RequestBody RetryRequest request, HttpServletResponse response) {
        if (!Boolean.TRUE.equals(request.getConfirmed()) || request.getRetryOfRunId() == null
                || request.getPersonalMethod() != null || request.getImages() != null && !request.getImages().isEmpty()
                || request.getTeamCode() != null && request.getAgentCode() != null) {
            throw new BusinessException(400, "请确认重试目标和本轮文本");
        }
        return startChat(request, response, request.getRetryOfRunId());
    }

    private SseEmitter startChat(AgentChatRequest request, HttpServletResponse response, Long retryOf) {
        if (request.getPersonalMethod() != null && !AssistantAccess.methods()) {
            throw new BusinessException(403, "无权使用个人方法");
        }
        if (request.getImages() != null && request.getImages().size() > 3) {
            throw new BusinessException("图片最多 3 张");
        }
        if (request.getImages() != null) {
            for (String image : request.getImages()) {
                if (image != null && image.length() > 3 * 1024 * 1024) {
                    throw new BusinessException("单张图片超过大小限制");
                }
            }
        }
        boolean teamMode = request.getTeamCode() != null && !request.getTeamCode().isBlank();
        if (!teamMode && (request.getAgentCode() == null || request.getAgentCode().isBlank())) {
            throw new BusinessException("agentCode 与 teamCode 必须二选一");
        }
        AiAgentConfig config = null;
        com.forge.modules.ai.entity.AiAgentTeam team = null;
        if (teamMode) {
            team = teamService.getEnabledByCode(request.getTeamCode());
            teamService.loadEnabledMembers(team.getId());
        } else {
            config = agentConfigService.listEnabled().stream()
                    .filter(c -> c.getAgentCode().equals(request.getAgentCode()))
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Agent 不存在或未启用: " + request.getAgentCode()));
        }
        Long userId = SecurityHelper.getCurrentUserId();
        // 分派恢复只接收位置，原任务、工具范围和完成标记均在本人身份仍在请求线程时核对。
        var selected = request instanceof RetryRequest retry ? retry.getRecoverAssignments() : null;
        var recovery = selected == null ? null : sources.requireRecovery(retryOf, request.getConversationId(),
                team, request.getContent(), selected);
        var original = recovery != null ? recovery.original() : retryOf == null ? null
                : sources.requireRetry(retryOf, request.getConversationId(), config, team);
        final AiAgentConfig finalConfig = config;
        final com.forge.modules.ai.entity.AiAgentTeam finalTeam = team;
        // agentScheduler 池线程不继承请求线程租户上下文，图内查询依赖它——提交前快照传递
        final Long tenantSnapshot = TenantContextHolder.getTenantId();

        // SseEmitter 手工桥（与 AiChatController 同款）：MVC request(1)×Flux.create 唤醒丢失、
        // publishOn×高频帧 20s+ 停顿两条坑都绕开，每帧 emitter.send 显式 flush。
        // Agent 专用线程池执行（与 boundedElastic 隔离，防止并发团队任务耗尽公共线程池）
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean done = new AtomicBoolean(false);
        emitter.onTimeout(() -> completeQuietly(emitter, done));
        emitter.onCompletion(() -> done.set(true));
        emitter.onError(error -> done.set(true));
        Flux.<String>create(sink -> {
            // 池线程回放请求线程租户快照（与 ConversationalAssistantGraph.toolsNode 同款），结束清理防池线程污染
            if (tenantSnapshot != null) {
                TenantContextHolder.setTenantId(tenantSnapshot);
            }
            try {
                AiAgentRun finished;
                if (recovery != null) {
                    finished = graphRunner.recoverTeam(recovery, finalTeam, event -> sink.next(toFrame(event)));
                } else if (original != null) {
                    finished = graphRunner.retryChat(original, finalConfig, finalTeam, request.getContent(),
                            event -> sink.next(toFrame(event)));
                } else if (finalTeam != null) {
                    finished = graphRunner.runTeamStream(finalTeam, request.getConversationId(), userId, "CONVERSATION",
                            request.getContent(), request.getImages(),
                            event -> sink.next(toFrame(event)), request.getPersonalMethod());
                } else {
                    finished = graphRunner.runStream(finalConfig, request.getConversationId(), userId, "CONVERSATION",
                            request.getContent(), request.getImages(),
                            event -> sink.next(toFrame(event)), request.getPersonalMethod());
                }
                if (finished != null && AiAgentRun.STATUS_FAILED.equals(finished.getStatus())) {
                    sink.next(toFrame(new AgentEvents.AgentEvent(AgentEvents.Type.ERROR, null, "run",
                            Map.of("runId", finished.getId().toString(), "message", "Agent 执行失败",
                                    "failureCode", finished.getFailureCode() == null ? "RUN_FAILED" : finished.getFailureCode()))));
                }
                sink.complete();
            } catch (Exception e) {
                // 两节点可能同时完成预检。最后由新运行唯一索引决定谁能启动，败方只能刷新原会话。
                if (original != null && e instanceof DuplicateKeyException) {
                    sink.next(toFrame(new AgentEvents.AgentEvent(AgentEvents.Type.ERROR, null, "run",
                            Map.of("failureCode", "DUPLICATE"))));
                    sink.complete();
                    return;
                }
                log.error("Agent SSE 执行异常", e);
                sink.next(toFrame(new AgentEvents.AgentEvent(AgentEvents.Type.ERROR, null, "run",
                        Map.of("message", "Agent 执行失败"))));
                sink.complete();
            } finally {
                if (tenantSnapshot != null) {
                    TenantContextHolder.clear();
                }
            }
        }).subscribeOn(agentScheduler).subscribe(
                frame -> {
                    if (done.get()) return;
                    try {
                        emitter.send(frame);
                    } catch (IOException | IllegalStateException disconnected) {
                        // 写失败由 Servlet 容器收尾。向订阅器抛错会取消 subscribeOn 的工作线程，
                        // 使仍在执行工具的图提前收流。这里只关闭推送，后续步骤和结果继续落库。
                        done.set(true);
                        log.debug("Agent 对话推送已断开，原运行继续执行");
                    }
                },
                error -> completeQuietly(emitter, done),
                () -> completeQuietly(emitter, done));
        return emitter;
    }

    private void completeQuietly(SseEmitter emitter,
                                 AtomicBoolean done) {
        if (done.compareAndSet(false, true)) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 重复完成可接受
            }
        }
    }

    private String toFrame(AgentEvents.AgentEvent event) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("event", event.type().name());
        frame.put("node", event.node());
        frame.put("name", event.name());
        frame.put("data", event.payload());
        try {
            return objectMapper.writeValueAsString(frame);
        } catch (Exception e) {
            return "{\"event\":\"ERROR\"}";
        }
    }

    // ========== 请求 DTO ==========

    /** 主动重试只接受已确认的原运行和新文本，目标编码、会话与实际对象由服务端比对。 */
    @lombok.Getter
    @lombok.Setter
    public static class RetryRequest extends AgentChatRequest {
        @NotNull @Positive
        private Long retryOfRunId;
        @NotNull @AssertTrue
        private Boolean confirmed;
        /** 用户勾选的失败分派位置。空数组仅恢复总结，缺省为普通整轮重试。 */
        @Size(max = 240)
        private List<@NotNull @Size(max = 4) String> recoverAssignments;
    }

    /** 交互式运行输入，不接受后台执行身份或工具权限。 */
    @lombok.Data
    public static class AgentChatRequest {
        /** 用户明确选择的本轮个人方法。仅传编号和选择时的重置版本。 */
        @Valid
        private Selection personalMethod;

        /** 单 Agent 模式编码（与 teamCode 二选一） */
        private String agentCode;

        /** 团队协作模式编码（与 agentCode 二选一，优先） */
        private String teamCode;

        private Long conversationId;

        @jakarta.validation.constraints.NotBlank(message = "消息内容不能为空")
        private String content;

        private List<String> images;
    }
}
