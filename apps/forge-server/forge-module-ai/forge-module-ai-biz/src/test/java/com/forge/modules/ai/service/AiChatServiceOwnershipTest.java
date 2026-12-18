package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiConversation;
import com.forge.modules.ai.entity.AiMessage;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiConversationMapper;
import com.forge.modules.ai.mapper.AiMessageMapper;
import com.forge.modules.ai.service.impl.AiChatServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 会话资源归属校验单元测试（安全堵口第一批 T3）：
 * 非管理员的读/写/删/流式上下文 均限本人会话，404 语义不泄露存在性。
 */
@ExtendWith(MockitoExtension.class)
class AiChatServiceOwnershipTest {

    private static final Long OWNER = 1L;
    private static final Long OUTSIDER = 9L;
    private static final Long CONV_ID = 100L;

    @Mock
    private LlmClient llmClient;
    @Mock
    private AiModelResolver modelResolver;
    @Mock
    private AiConversationMapper conversationMapper;
    @Mock
    private AiMessageMapper messageMapper;
    @Mock
    private TransactionOperations transactions;
    @Mock
    private AiUsageRecorder usageRecorder;

    @Mock
    private MemoryRecall memories;
    private AiChatServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        // MP 3.5.17：纯单测下 LambdaQueryWrapper 需要实体 TableInfo 缓存
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AiConversation.class);
        TableInfoHelper.initTableInfo(assistant, AiMessage.class);
    }

    @BeforeEach
    void setUp() {
        service = new AiChatServiceImpl(llmClient, modelResolver, conversationMapper,
                messageMapper, usageRecorder, transactions, new ObjectMapper(), memories);
        UserContext user = new UserContext();
        user.setUserId(OUTSIDER);
        user.setAccountType(0);
        UserContext.set(user);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private AiConversation ownedConversation() {
        AiConversation conversation = new AiConversation();
        conversation.setId(CONV_ID);
        conversation.setConversationId("conv-uuid-100");
        conversation.setUserId(OWNER);
        conversation.setTitle("他人的会话");
        when(conversationMapper.selectById(CONV_ID)).thenReturn(conversation);
        return conversation;
    }

    @Test
    @DisplayName("非管理员读他人会话被拒（404，不泄露存在性）")
    void getConversation_shouldDenyOutsider() {
        ownedConversation();
        BusinessException ex = assertThrows(BusinessException.class, () -> service.getConversation(CONV_ID));
        assertEquals(404, ex.getCode());
        verify(messageMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("非管理员读他人会话消息列表被拒（404）")
    void getMessages_shouldDenyOutsider() {
        ownedConversation();
        BusinessException ex = assertThrows(BusinessException.class, () -> service.getMessages(CONV_ID));
        assertEquals(404, ex.getCode());
    }

    @Test
    @DisplayName("非管理员删除他人会话被拒（404），不产生任何删除")
    void deleteConversation_shouldDenyOutsider() {
        ownedConversation();
        assertThrows(BusinessException.class, () -> service.deleteConversation(CONV_ID));
        verify(conversationMapper, never()).deleteById(any(Long.class));
        verify(messageMapper, never()).delete(any());
    }

    @Test
    @DisplayName("非管理员不能为他人会话开启流式请求")
    void chatStream_shouldDenyOutsider() {
        ownedConversation();
        stubTransaction();
        ChatRequest request = new ChatRequest();
        request.setConversationId(CONV_ID);
        request.setContent("hello");
        assertThrows(BusinessException.class, () -> service.chatStream(request));
        verify(messageMapper, never()).insert(any(AiMessage.class));
    }

    private void stubTransaction() {
        when(transactions.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
    }

    @Test
    @DisplayName("非管理员 sendMessage 指定他人会话被拒（404），不落消息不调 LLM")
    void sendMessage_shouldDenyOutsider() {
        ownedConversation();
        stubTransaction();
        ChatRequest request = new ChatRequest();
        request.setConversationId(CONV_ID);
        request.setContent("hello");
        assertThrows(BusinessException.class, () -> service.sendMessage(request));
        verify(messageMapper, never()).insert(any(AiMessage.class));
        verify(llmClient, never()).chat(any(), any());
    }

    @Test
    void 消息列表只标记已有父问题编号的回复() {
        ownedConversation().setUserId(OUTSIDER);
        var reply = new AiMessage();
        reply.setRole("assistant");
        reply.setParentMessageId("question");
        var legacy = new AiMessage();
        legacy.setRole("assistant");
        when(messageMapper.selectList(any())).thenReturn(List.of(reply, legacy));
        var messages = service.getMessages(CONV_ID);
        assertTrue(messages.getFirst().isQuestionLinked());
        assertFalse(messages.getLast().isQuestionLinked());
    }

    @Test
    void 流结束后先更新回复再发出完成帧() {
        ChatRequest request = streamRequest(Flux.just(StreamFrame.content("正文"), StreamFrame.done(14L, 6L)));
        when(messageMapper.update(any(), any())).thenAnswer(invocation -> {
            assertEquals(17L, TenantContextHolder.getTenantId());
            return 1;
        });
        TenantContextHolder.setTenantId(17L);
        try {
            Flux<String> frames = service.chatStream(request);
            // 模拟 SSE 异步线程没有请求线程租户，服务必须恢复发起时的租户。
            TenantContextHolder.setTenantId(28L);
            List<String> events = frames.doOnNext(frame -> {
                if ("[DONE]".equals(frame)) {
                    verify(messageMapper).update(any(), any());
                    verify(usageRecorder).record(org.mockito.ArgumentMatchers.eq(OUTSIDER), org.mockito.ArgumentMatchers.eq(5L),
                            org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.eq(14),
                            org.mockito.ArgumentMatchers.eq(6), org.mockito.ArgumentMatchers.anyInt());
                }
            }).collectList().block(Duration.ofSeconds(2));
            assertEquals(List.of("{\"messageId\":\"2\"}", "{\"content\":\"正文\"}", "[DONE]"), events);
            assertEquals(28L, TenantContextHolder.getTenantId());
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    void 上游断流标记失败并且不发出完成帧() {
        ChatRequest request = streamRequest(Flux.just(StreamFrame.content("部分正文")));
        when(messageMapper.update(any(), any())).thenReturn(1);
        assertThrows(BusinessException.class, () -> service.chatStream(request).collectList()
                .block(Duration.ofSeconds(2)));
        verify(messageMapper).update(any(), any());
    }

    @Test
    void 普通对话只将记忆发给模型且不带回曾经使用过的旧回答() {
        ChatRequest request = streamRequest(Flux.just(StreamFrame.content("正文"), StreamFrame.done(2L, 3L)));
        when(messageMapper.update(any(), any())).thenReturn(1);
        var previous = new AiMessage();
        previous.setId(88L);
        previous.setContent("不再可见的历史");
        previous.setRole("assistant");
        when(messageMapper.selectList(any())).thenReturn(List.of(previous));
        when(memories.referenced(List.of(88L), false)).thenReturn(Set.of(88L));
        when(memories.chat(eq(OUTSIDER), eq(OUTSIDER), eq(2L), eq("问题"), anyLong(), isNull())).thenReturn(() -> "个人偏好");
        service.chatStream(request).collectList().block(Duration.ofSeconds(2));
        var sent = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llmClient).streamFrames(sent.capture(), any());
        assertTrue(sent.getValue().getContent().contains("个人偏好"));
        assertTrue(sent.getValue().getMessages().isEmpty());
        assertEquals("问题", request.getContent());
        var saved = ArgumentCaptor.forClass(AiMessage.class);
        verify(messageMapper, times(2)).insert(saved.capture());
        assertEquals("问题", saved.getAllValues().getFirst().getContent());
    }

    @Test
    void 普通对话显式方法仅在本次模型调用生效且不发送方法编号() {
        ChatRequest request = streamRequest(Flux.just(StreamFrame.content("正文"), StreamFrame.done(2L, 3L)));
        var choice = new Selection(19L, 3);
        request.setPersonalMethod(choice);
        when(messageMapper.update(any(), any())).thenReturn(1);
        when(memories.chat(eq(OUTSIDER), eq(OUTSIDER), eq(2L), eq("问题"), anyLong(), eq(choice)))
                .thenReturn(() -> "仅本轮的个人步骤");
        service.chatStream(request).collectList().block(Duration.ofSeconds(2));
        var sent = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llmClient).streamFrames(sent.capture(), any());
        assertTrue(sent.getValue().getContent().contains("仅本轮的个人步骤"));
        assertNull(sent.getValue().getPersonalMethod());
        assertEquals("问题", request.getContent());
        var saved = ArgumentCaptor.forClass(AiMessage.class);
        verify(messageMapper, times(2)).insert(saved.capture());
        assertEquals("问题", saved.getAllValues().getFirst().getContent());
    }

    private ChatRequest streamRequest(Flux<StreamFrame> frames) {
        ownedConversation().setUserId(OUTSIDER);
        stubTransaction();
        doAnswer(invocation -> {
            Consumer<TransactionStatus> callback = invocation.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        var model = new AiModelConfig();
        model.setId(5L);
        model.setModelType("text");
        when(modelResolver.resolve(any())).thenReturn(model);
        when(conversationMapper.update(any(), any())).thenReturn(1);
        var ids = new AtomicInteger();
        when(messageMapper.insert(any(AiMessage.class))).thenAnswer(invocation -> {
            AiMessage message = invocation.getArgument(0);
            message.setId((long) ids.incrementAndGet());
            return 1;
        });
        when(llmClient.streamFrames(any(), any())).thenReturn(frames);
        ChatRequest request = new ChatRequest();
        request.setConversationId(CONV_ID);
        request.setContent("问题");
        return request;
    }

    @Test
    @DisplayName("本人会话正常读取")
    void getConversation_shouldAllowOwner() {
        AiConversation conversation = ownedConversation();
        conversation.setUserId(OUTSIDER);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        var response = service.getConversation(CONV_ID);
        assertEquals(CONV_ID, response.getId());
    }

    @Test
    @DisplayName("历史类型 1 豁免可读任意会话")
    void getConversation_shouldAllowAdmin() {
        ownedConversation();
        UserContext.get().setAccountType(1);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        var response = service.getConversation(CONV_ID);
        assertTrue(response != null);
    }

    @Test
    @DisplayName("会话不存在与无权同样 404（不可区分）")
    void getConversation_notFound() {
        when(conversationMapper.selectById(CONV_ID)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.getConversation(CONV_ID));
        assertEquals(404, ex.getCode());
    }

    @Test
    void administratorsCannotReadOthersConversations() {
        var conversation = ownedConversation();
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        UserContext.get().setRoles(List.of(role));
        for (int type : List.of(0, 2)) {
            UserContext.get().setAccountType(type);
            assertTrue(SecurityHelper.isAdmin());
            assertEquals(404, assertThrows(BusinessException.class,
                    () -> service.getConversation(conversation.getId())).getCode());
        }
    }
}
