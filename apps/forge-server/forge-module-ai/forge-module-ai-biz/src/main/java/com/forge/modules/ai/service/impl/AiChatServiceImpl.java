package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.request.CreateConversationRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.response.ConversationResponse;
import com.forge.modules.ai.dto.response.MessageResponse;
import com.forge.modules.ai.entity.AiConversation;
import com.forge.modules.ai.entity.AiMessage;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.service.AiUsageRecorder;
import com.forge.modules.ai.mapper.AiConversationMapper;
import com.forge.modules.ai.mapper.AiMessageMapper;
import com.forge.modules.ai.service.AiChatService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiPersonalAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * AI对话服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiChatServiceImpl implements AiChatService {

    private final LlmClient llmClient;
    private final AiModelResolver modelResolver;
    private final AiConversationMapper conversationMapper;
    private final AiMessageMapper messageMapper;
    private final AiUsageRecorder usageRecorder;
    private final TransactionOperations transactions;
    private final ObjectMapper objectMapper;
    private final MemoryRecall memories;

    @Override
    @Transactional
    public ConversationResponse createConversation(CreateConversationRequest request) {
        AiConversation conversation = new AiConversation();
        conversation.setConversationId(UUID.randomUUID().toString());
        conversation.setUserId(SecurityHelper.getCurrentUserId());
        conversation.setTitle(request.getTitle());
        conversation.setModelId(request.getModelId());
        conversation.setStatus(1);
        conversation.setTotalMessages(0);
        conversation.setTotalTokens(0);
        conversationMapper.insert(conversation);

        return toConversationResponse(conversation);
    }

    @Override
    public Page<ConversationResponse> pageConversationList(Integer pageNum, Integer pageSize, Long modelId) {
        LambdaQueryWrapper<AiConversation> wrapper = new LambdaQueryWrapper<>();
        // 会话按用户隔离，仅历史类型 1 保留原有豁免
        if (!AiPersonalAccess.hasLegacyAccess()) {
            wrapper.eq(AiConversation::getUserId, AiPersonalAccess.requireUserId());
        }
        wrapper.eq(modelId != null, AiConversation::getModelId, modelId)
               .orderByDesc(AiConversation::getUpdateTime);

        Page<AiConversation> page = conversationMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        Page<ConversationResponse> resultPage = new Page<>(pageNum, pageSize);
        resultPage.setRecords(page.getRecords().stream().map(this::toConversationResponse).collect(Collectors.toList()));
        resultPage.setTotal(page.getTotal());
        return resultPage;
    }

    @Override
    public ConversationResponse getConversation(Long conversationId) {
        AiConversation conversation = requireOwnedConversation(conversationId);
        ConversationResponse response = toConversationResponse(conversation);

        // 获取消息列表
        LambdaQueryWrapper<AiMessage> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AiMessage::getConversationId, conversation.getConversationId())
                .ne(AiMessage::getStatus, 2)
                .orderByAsc(AiMessage::getId);
        List<AiMessage> messages = messageMapper.selectList(wrapper);
        response.setMessages(messages.stream().map(this::toInnerMessageResponse).collect(Collectors.toList()));

        return response;
    }

    @Override
    public List<MessageResponse> getMessages(Long conversationId) {
        AiConversation conversation = requireOwnedConversation(conversationId);

        LambdaQueryWrapper<AiMessage> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AiMessage::getConversationId, conversation.getConversationId())
                .ne(AiMessage::getStatus, 2)
                .orderByAsc(AiMessage::getId);
        List<AiMessage> messages = messageMapper.selectList(wrapper);

        return messages.stream().map(this::toMessageResponse).collect(Collectors.toList());
    }

    @Override
    @Transactional
    public void updateTitle(Long conversationId, String title) {
        AiConversation conversation = requireOwnedConversation(conversationId);
        conversation.setTitle(title);
        conversationMapper.updateById(conversation);
    }

    /** 标题生成提示词：短中文标题，直接输出文本，禁止装饰符号 */
    private static final String TITLE_PROMPT_TEMPLATE = "你是会话标题生成器。请根据用户消息生成一个简短的中文对话标题。"
            + "要求：直接输出标题文本，不要任何解释或前后缀；不超过20个字；概括用户核心意图；"
            + "不要使用引号、书名号、emoji、序号，也不要以句号结尾。\n\n用户消息：";

    /** 标题生成输入截断长度（字符） */
    private static final int TITLE_INPUT_MAX_LEN = 500;

    /** 生成标题兜底截断长度（字符） */
    private static final int TITLE_MAX_LEN = 30;

    /** 模型常用来包裹标题的成对符号（两串下标一一对应） */
    private static final String TITLE_WRAP_OPENERS = "\"'“‘「『《";
    private static final String TITLE_WRAP_CLOSERS = "\"'”’」』》";

    @Override
    public String generateTitle(Long conversationId, String content) {
        AiConversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null
                || !Objects.equals(conversation.getUserId(), SecurityHelper.getCurrentUserId())) {
            return null;
        }
        String currentTitle = conversation.getTitle();
        // 仅占位标题生成：天然保证「只生成一次」且不覆盖用户手动改过的标题。
        // 注：Agent 前缀即视为占位（用户手改成 Agent 前缀名的场景极罕见，覆盖一次可接受）
        if (!isPlaceholderTitle(currentTitle)) {
            return null;
        }
        String input = content.length() > TITLE_INPUT_MAX_LEN ? content.substring(0, TITLE_INPUT_MAX_LEN) : content;
        ChatRequest titleRequest = new ChatRequest();
        titleRequest.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), conversation.getUserId(),
                "TITLE", null, null, null, null, List.of()));
        titleRequest.setModelId(conversation.getModelId());
        titleRequest.setContent(TITLE_PROMPT_TEMPLATE + input);
        titleRequest.setTemperature(0.3);
        AiModelConfig modelConfig = modelResolver.resolve(titleRequest);
        if (modelConfig == null) {
            log.warn("会话标题生成跳过：无可用启用模型，conversationId={}", conversationId);
            return null;
        }
        ChatResponse response = llmClient.chat(titleRequest, modelConfig);
        recordUsage(modelConfig, response);
        if (response == null || !Boolean.TRUE.equals(response.getSuccess())) {
            log.warn("会话标题生成失败：conversationId={}，原因={}", conversationId,
                    response == null ? "响应为空" : response.getErrorMessage());
            return null;
        }
        String cleaned = cleanGeneratedTitle(response.getContent());
        if (cleaned == null) {
            log.warn("会话标题生成结果清洗后为空：conversationId={}", conversationId);
            return null;
        }
        boolean agentConversation = currentTitle != null
                && (currentTitle.trim().startsWith("Agent：") || currentTitle.trim().startsWith("Agent:"));
        String newTitle = agentConversation ? "Agent：" + cleaned : cleaned;
        // 乐观锁条件更新：WHERE title=生成前的占位旧值。LLM 生成耗时期间用户手动改名或
        // 并发生成已落库时 0 行命中，放弃覆盖（保住用户手动标题）
        LambdaUpdateWrapper<AiConversation> casUpdate = new LambdaUpdateWrapper<AiConversation>()
                .eq(AiConversation::getId, conversationId)
                .set(AiConversation::getTitle, newTitle);
        if (currentTitle == null) {
            casUpdate.isNull(AiConversation::getTitle);
        } else {
            casUpdate.eq(AiConversation::getTitle, currentTitle);
        }
        int updated = conversationMapper.update(null, casUpdate);
        if (updated == 0) {
            log.info("会话标题已被并发生成或手动修改，放弃覆盖: conversationId={}", conversationId);
            return null;
        }
        return newTitle;
    }

    /** 占位标题判定：空 / 新对话 / 与 xx 的对话 / Agent 前缀 */
    private boolean isPlaceholderTitle(String title) {
        if (title == null || title.isBlank()) {
            return true;
        }
        String trimmed = title.trim();
        return "新对话".equals(trimmed)
                || (trimmed.startsWith("与 ") && trimmed.endsWith(" 的对话"))
                || trimmed.startsWith("Agent：")
                || trimmed.startsWith("Agent:");
    }

    /** 清洗生成结果：折叠空白、去结尾句号、剥整体包裹的成对符号、截断；清洗后为空返回 null */
    private String cleanGeneratedTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        // 只剥「整体成对包裹」的符号：标题内部的书名号/引号属于正文（如「《三体》读后感」），不能动
        String previous;
        do {
            previous = cleaned;
            cleaned = cleaned.replaceAll("[。.\\s]+$", "");
            if (cleaned.length() >= 2) {
                int pair = TITLE_WRAP_OPENERS.indexOf(cleaned.charAt(0));
                int last = cleaned.length() - 1;
                if (pair >= 0 && cleaned.indexOf(TITLE_WRAP_CLOSERS.charAt(pair), 1) == last) {
                    cleaned = cleaned.substring(1, last).trim();
                }
            }
        } while (!cleaned.equals(previous));
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.length() > TITLE_MAX_LEN) {
            // 截断点落在代理对中间时回退一位，避免留下半个字符
            int end = Character.isHighSurrogate(cleaned.charAt(TITLE_MAX_LEN - 1)) ? TITLE_MAX_LEN - 1 : TITLE_MAX_LEN;
            cleaned = cleaned.substring(0, end);
        }
        return cleaned;
    }

    @Override
    @Transactional
    public void deleteConversation(Long conversationId) {
        AiConversation conversation = requireOwnedConversation(conversationId);
        // 删除消息
        LambdaQueryWrapper<AiMessage> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AiMessage::getConversationId, conversation.getConversationId());
        messageMapper.delete(wrapper);

        // 删除对话
        conversationMapper.deleteById(conversationId);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MessageResponse sendMessage(ChatRequest request) {
        ChatTurn turn = startTurn(request);
        ChatResponse result;
        try {
            result = llmClient.chat(forModel(request, turn), turn.model());
        } catch (RuntimeException e) {
            finishTurn(turn, "", null, null, null, "模型调用失败");
            throw e;
        }
        boolean success = Boolean.TRUE.equals(result.getSuccess()) && result.getContent() != null;
        String error = success ? null : Objects.toString(result.getErrorMessage(), "模型没有返回回复");
        if (result.getModelId() != null) {
            turn.reply().setModelId(result.getModelId());
        }
        AiMessage message = finishTurn(turn, success ? result.getContent() : "", null,
                result.getInputTokens(), result.getOutputTokens(), error);
        recordUsage(turn.model(), result);
        if (error != null) {
            throw new BusinessException(error);
        }
        MessageResponse response = toMessageResponse(message);
        response.setConversationId(turn.conversationId());
        return response;
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Flux<String> chatStream(ChatRequest request) {
        ChatTurn turn = startTurn(request);
        long startNanos = System.nanoTime();
        StringBuffer content = new StringBuffer();
        StringBuffer reasoning = new StringBuffer();
        return Flux.concat(Mono.fromSupplier(() -> json(Map.of("messageId", turn.reply().getId().toString()))),
                        Flux.defer(() -> llmClient.streamFrames(forModel(request, turn), turn.model()))
                                .timeout(Duration.ofMinutes(3))
                                .mapNotNull(frame -> streamEvent(turn, frame, content, reasoning, startNanos)))
                .take(Duration.ofMinutes(5))
                .takeUntil("[DONE]"::equals)
                .concatWith(Flux.defer(() -> {
                    if (turn.finished().get()) {
                        return Flux.empty();
                    }
                    return Flux.error(new BusinessException("模型连接提前中断"));
                }))
                .doOnError(error -> finishStreamFailure(turn, content, reasoning, startNanos, "流式回复未完成"))
                .doOnCancel(() -> finishStreamFailure(turn, content, reasoning, startNanos, "会话连接已关闭"));
    }

    private String streamEvent(ChatTurn turn, StreamFrame frame, StringBuffer content, StringBuffer reasoning,
                               long startNanos) {
        return switch (frame.type()) {
            case CONTENT -> appendFrame(content, "content", frame.text());
            case REASONING -> appendFrame(reasoning, "reasoning", frame.text());
            case DONE -> {
                if (content.isEmpty() && reasoning.isEmpty()) {
                    throw new BusinessException("模型没有返回回复");
                }
                int input = tokenCount(frame.promptTokens());
                int output = tokenCount(frame.completionTokens());
                finishTurn(turn, content.toString(), reasoning.toString(), input, output, null);
                recordStreamUsage(turn, true, input, output, startNanos);
                yield "[DONE]";
            }
        };
    }

    private String appendFrame(StringBuffer buffer, String key, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        buffer.append(text);
        return json(Map.of(key, text));
    }

    private String json(Map<String, String> frame) {
        return objectMapper.writeValueAsString(frame);
    }

    private int tokenCount(Long tokens) {
        return tokens == null ? 0 : (int) Math.clamp(tokens, 0L, Integer.MAX_VALUE);
    }

    private void finishStreamFailure(ChatTurn turn, StringBuffer content, StringBuffer reasoning,
                                     long startNanos, String error) {
        if (!turn.finished().get()) {
            try {
                finishTurn(turn, content.toString(), reasoning.toString(), null, null, error);
                recordStreamUsage(turn, false, 0, 0, startNanos);
            } catch (RuntimeException e) {
                log.warn("保存流式回复失败 messageId={}", turn.reply().getId(), e);
            }
        }
    }

    /** 先校验资源与模型，再在短事务中预留本轮消息。上游调用在事务结束后开始。 */
    private ChatTurn startTurn(ChatRequest request) {
        return transactions.execute(status -> {
            Long userId = SecurityHelper.getCurrentUserId();
            AiConversation conversation = request.getConversationId() == null ? null
                    : requireOwnedConversation(request.getConversationId());
            if (conversation != null && request.getModelId() == null && request.getModelName() == null) {
                request.setModelId(conversation.getModelId());
            }
            AiModelConfig model = modelResolver.resolve(request);
            if (model == null) {
                throw new BusinessException("没有可用的模型配置，请先在模型管理中启用兼容模型");
            }
            if (conversation == null) {
                conversation = new AiConversation();
                conversation.setConversationId(UUID.randomUUID().toString());
                conversation.setUserId(userId);
                conversation.setModelId(model.getId());
                conversation.setTitle("新对话");
                conversation.setStatus(1);
                conversation.setTotalMessages(0);
                conversation.setTotalTokens(0);
                conversationMapper.insert(conversation);
            }
            request.setConversationId(conversation.getId());
            long remaining = loadRecentHistory(request, conversation, model);
            AiMessage input = newMessage(conversation, "user", request.getContent(), 1);
            AiMessage reply = newMessage(conversation, "assistant", "", 2);
            reply.setModelId(model.getId());
            reply.setParentMessageId(input.getMessageId());
            // 先锁定仍然存活的会话。若删除已生效，回滚本次消息预留。
            int updated = conversationMapper.update(null, new LambdaUpdateWrapper<AiConversation>()
                    .eq(AiConversation::getId, conversation.getId())
                    .setSql("total_messages = COALESCE(total_messages, 0) + 2")
                    .set(AiConversation::getLastMessageTime, LocalDateTime.now()));
            if (updated == 0) {
                throw new BusinessException(404, "会话不存在");
            }
            messageMapper.insert(input);
            messageMapper.insert(reply);
            return new ChatTurn(conversation.getId(), userId, TenantContextHolder.getTenantId(),
                    TenantContextHolder.isIgnore(), model, reply, new AtomicBoolean(),
                    memories.chat(conversation.getUserId(), userId, reply.getId(), input.getContent(),
                            remaining - 32, request.getPersonalMethod()));
        });
    }

    /** 获取最近的已完成消息。按字节估算输入上限，预留当前消息和输出所需空间。 */
    private long loadRecentHistory(ChatRequest request, AiConversation conversation, AiModelConfig model) {
        List<AiMessage> recent = messageMapper.selectList(new LambdaQueryWrapper<AiMessage>()
                .eq(AiMessage::getConversationId, conversation.getConversationId())
                .eq(AiMessage::getStatus, 1)
                .orderByDesc(AiMessage::getId)
                .last("LIMIT 20"));
        List<ChatRequest.MessageItem> history = new ArrayList<>();
        int window = model.getContextWindow() == null ? 8192 : model.getContextWindow();
        Integer outputLimit = llmClient.resolveOutputTokens(request, model);
        long budget = (long) window - Math.max(0, outputLimit == null ? 0 : outputLimit)
                - messageBudget(request.getContent());
        // 旧回复可能复述长期记忆或仅本轮使用的个人方法，不能通过短期历史重新带入。
        var referenced = memories.referenced(recent.stream().map(AiMessage::getId).filter(Objects::nonNull).toList(), false);
        for (AiMessage message : recent) {
            if (referenced.contains(message.getId())) continue;
            int cost = messageBudget(message.getContent());
            if (budget < cost) break;
            budget -= cost;
            ChatRequest.MessageItem item = new ChatRequest.MessageItem();
            item.setRole(message.getRole());
            item.setContent(message.getContent());
            history.add(item);
        }
        request.setMessages(history.reversed());
        return budget;
    }

    /** 普通对话只在请求上游前构造副本，原消息、标题和日志参数均不混入参考资料。 */
    private ChatRequest forModel(ChatRequest original, ChatTurn turn) {
        // 流式发起时登录线程可能已经退出，归属取已校验的会话快照。
        original.setCostOrigin(new Origin(turn.tenantId(), turn.userId(), "CHAT", null, null, null, null, List.of()));
        String references = turn.references() == null ? "" : turn.references().get();
        if (references.isBlank() && original.getPersonalMethod() == null) return original;
        // 个人方法编号只用于本地授权和登记，即使订阅前已撤回，也不能进入供应商请求。
        var modelInput = new ChatRequest();
        BeanUtils.copyProperties(original, modelInput, "personalMethod");
        if (!references.isBlank()) modelInput.setContent(references + "本次问题\n" + original.getContent());
        return modelInput;
    }

    private int messageBudget(String content) {
        return content.getBytes(StandardCharsets.UTF_8).length + 8;
    }

    private AiMessage newMessage(AiConversation conversation, String role, String content, int status) {
        AiMessage message = new AiMessage();
        message.setMessageId(UUID.randomUUID().toString());
        message.setConversationId(conversation.getConversationId());
        message.setRole(role);
        message.setContent(content);
        message.setStatus(status);
        message.setCreateTime(LocalDateTime.now());
        return message;
    }

    /** 回复归属在发起时确定。CAS 防止取消和终态并发覆盖，写成功后才对前端发 DONE。 */
    private AiMessage finishTurn(ChatTurn turn, String text, String reasoning, Integer input, Integer output,
                                 String error) {
        AiMessage reply = turn.reply();
        withTurnTenant(turn, () -> transactions.executeWithoutResult(status -> {
            int updated = messageMapper.update(null, new LambdaUpdateWrapper<AiMessage>()
                    .eq(AiMessage::getId, reply.getId())
                    .eq(AiMessage::getStatus, 2)
                    .set(AiMessage::getModelId, reply.getModelId())
                    .set(AiMessage::getContent, text)
                    .set(AiMessage::getReasoningContent, reasoning)
                    .set(AiMessage::getInputTokens, input == null ? 0 : input)
                    .set(AiMessage::getOutputTokens, output == null ? 0 : output)
                    .set(AiMessage::getErrorMsg, error)
                    .set(AiMessage::getStatus, error == null ? 1 : 0));
            if (updated == 0) {
                throw new BusinessException("本轮回复已经结束或会话已被删除");
            }
            long tokens = (input == null ? 0L : input) + (output == null ? 0L : output);
            conversationMapper.update(null, new LambdaUpdateWrapper<AiConversation>()
                    .eq(AiConversation::getId, turn.conversationId())
                    .setSql("total_tokens = COALESCE(total_tokens, 0) + {0}", tokens));
        }));
        turn.finished().set(true);
        reply.setStatus(error == null ? 1 : 0);
        reply.setContent(text);
        reply.setReasoningContent(reasoning);
        reply.setInputTokens(input);
        reply.setOutputTokens(output);
        return reply;
    }

    private void recordStreamUsage(ChatTurn turn, boolean success, int input, int output, long startNanos) {
        withTurnTenant(turn, () -> usageRecorder.record(turn.userId() == null ? 0L : turn.userId(),
                turn.model().getId(), success, input, output,
                (int) Duration.ofNanos(System.nanoTime() - startNanos).toMillis()));
    }

    /** 恢复发起线程的租户快照，保证异步终态更新和记账落在正确租户中。 */
    private void withTurnTenant(ChatTurn turn, Runnable action) {
        Long tenant = TenantContextHolder.getTenantId();
        boolean ignored = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(turn.tenantId());
            TenantContextHolder.setIgnore(turn.tenantIgnored());
            action.run();
        } finally {
            TenantContextHolder.setTenantId(tenant);
            TenantContextHolder.setIgnore(ignored);
        }
    }

    private record ChatTurn(Long conversationId, Long userId, Long tenantId, boolean tenantIgnored,
                            AiModelConfig model, AiMessage reply, AtomicBoolean finished, Supplier<String> references) {
    }

    /** 非流式调用在有确定模型和结果时记录用量。 */
    private void recordUsage(AiModelConfig modelConfig, ChatResponse response) {
        if (response == null) {
            return;
        }
        Long userId = SecurityHelper.getCurrentUserId();
        usageRecorder.record(userId == null ? 0L : userId,
                response.getModelId() == null ? modelConfig.getId() : response.getModelId(),
                Boolean.TRUE.equals(response.getSuccess()),
                response.getInputTokens() == null ? 0 : response.getInputTokens(),
                response.getOutputTokens() == null ? 0 : response.getOutputTokens(),
                response.getResponseTime() == null ? 0 : response.getResponseTime().intValue());
    }

    @Override
    public List<ConversationResponse> getConversationList() {
        LambdaQueryWrapper<AiConversation> wrapper = new LambdaQueryWrapper<>();
        // 遗留全量接口与分页查询共用同一归属规则
        if (!AiPersonalAccess.hasLegacyAccess()) {
            wrapper.eq(AiConversation::getUserId, AiPersonalAccess.requireUserId());
        }
        wrapper.orderByDesc(AiConversation::getCreateTime);
        List<AiConversation> conversations = conversationMapper.selectList(wrapper);
        return conversations.stream().map(this::toConversationResponse).collect(Collectors.toList());
    }

    // ========== 私有方法 ==========

    /**
     * 除历史豁免外仅可操作本人会话，不存在或无权统一按 404 处理。
     */
    private AiConversation requireOwnedConversation(Long conversationId) {
        AiConversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null || !isConversationOwner(conversation)) {
            throw new BusinessException(404, "会话不存在");
        }
        return conversation;
    }

    private boolean isConversationOwner(AiConversation conversation) {
        return AiPersonalAccess.canAccess(conversation.getUserId());
    }

    private ConversationResponse toConversationResponse(AiConversation conversation) {
        ConversationResponse response = new ConversationResponse();
        response.setId(conversation.getId());
        response.setTitle(conversation.getTitle());
        response.setModelId(conversation.getModelId());
        response.setCreateTime(conversation.getCreateTime());
        response.setUpdateTime(conversation.getUpdateTime());
        response.setMessages(Collections.emptyList());
        return response;
    }

    private ConversationResponse.MessageResponse toInnerMessageResponse(AiMessage message) {
        ConversationResponse.MessageResponse response = new ConversationResponse.MessageResponse();
        response.setId(message.getId());
        response.setRole(message.getRole());
        response.setContent(message.getContent());
        response.setInputTokens(message.getInputTokens());
        response.setOutputTokens(message.getOutputTokens());
        response.setCreateTime(message.getCreateTime());
        return response;
    }

    private MessageResponse toMessageResponse(AiMessage message) {
        MessageResponse response = new MessageResponse();
        response.setId(message.getId());
        response.setRole(message.getRole());
        response.setContent(message.getContent());
        response.setReasoningContent(message.getReasoningContent());
        response.setStatus(message.getStatus());
        response.setQuestionLinked(message.getParentMessageId() != null && !message.getParentMessageId().isBlank());
        response.setInputTokens(message.getInputTokens());
        response.setOutputTokens(message.getOutputTokens());
        response.setCreateTime(message.getCreateTime());
        return response;
    }
}