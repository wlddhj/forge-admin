package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.request.CreateConversationRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.response.ConversationResponse;
import com.forge.modules.ai.dto.response.MessageResponse;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * AI对话服务接口
 */
public interface AiChatService {

    /**
     * 创建新对话
     */
    ConversationResponse createConversation(CreateConversationRequest request);

    /**
     * 分页获取对话列表
     */
    Page<ConversationResponse> pageConversationList(Integer pageNum, Integer pageSize, Long modelId);

    /**
     * 获取对话详情
     */
    ConversationResponse getConversation(Long conversationId);

    /**
     * 获取对话消息列表
     */
    List<MessageResponse> getMessages(Long conversationId);

    /**
     * 更新对话标题
     */
    void updateTitle(Long conversationId, String title);

    /**
     * AI 生成会话标题（仅占位标题会生成：新对话/与 xx 的对话/Agent：xx）。
     * 返回新标题；无需生成或失败时返回 null（静默，不抛错）。
     */
    String generateTitle(Long conversationId, String content);

    /**
     * 删除对话
     */
    void deleteConversation(Long conversationId);

    /** 运行一轮同步会话。用户输入和回复由服务端保存。 */
    MessageResponse sendMessage(ChatRequest request);

    /** 在请求线程校验会话并预留消息。流在同一条消息上记录完成、取消和失败结果。 */
    Flux<String> chatStream(ChatRequest request);

    /** 获取会话列表。 */
    List<ConversationResponse> getConversationList();
}
