package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer.ApprovalCommitted;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentApprovalResumerTest {

    private final AgentGraphRunner runner = mock(AgentGraphRunner.class);
    private final AiAgentRunMapper runMapper = mock(AiAgentRunMapper.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Queue<Runnable> pending = new ArrayDeque<>();
    private final ApprovalCommitted approval = new ApprovalCommitted(9L, 3L, 7L, true);
    private AnnotationConfigApplicationContext context;
    private TransactionTemplate transaction;
    private boolean reject;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiAgentRun.class);
    }

    @BeforeEach
    void setUp() {
        var manager = new TestTransactionManager();
        transaction = new TransactionTemplate(manager);
        var bridge = new AgentRunEventBridge(notifications, new ObjectMapper());
        context = new AnnotationConfigApplicationContext();
        context.registerBean(TransactionalEventListenerFactory.class);
        context.registerBean(AgentApprovalResumer.class, () -> new AgentApprovalResumer(
                runner, bridge, runMapper, notifications, task -> {
                    if (reject) {
                        throw new RejectedExecutionException("test pool is full");
                    }
                    pending.add(task);
                }, manager));
        context.refresh();
    }

    @AfterEach
    void tearDown() {
        context.close();
        TenantContextHolder.clear();
    }

    @Test
    void rollbackDoesNotScheduleResumeOrSendNotifications() {
        transaction.executeWithoutResult(status -> {
            context.publishEvent(approval);
            assertTrue(pending.isEmpty());
            status.setRollbackOnly();
        });

        assertTrue(pending.isEmpty());
        verifyNoInteractions(runner, notifications);
    }

    @Test
    void startsAfterCommitWithEventTenantAndRestoresWorkerContext() {
        when(runner.resume(eq(9L), eq(true), any())).thenAnswer(invocation -> {
            assertEquals(7L, TenantContextHolder.getTenantId());
            assertFalse(TenantContextHolder.isIgnore());
            AiAgentRun finished = new AiAgentRun();
            finished.setStatus(AiAgentRun.STATUS_SUCCEEDED);
            return finished;
        });
        commitApproval();
        TenantContextHolder.setTenantId(11L);
        TenantContextHolder.setIgnore(true);

        pending.remove().run();

        verify(runner).resume(eq(9L), eq(true), any());
        assertEquals(11L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    void missingConfigBeforeResumeFinalizesRunAsFailed() {
        when(runner.resume(eq(9L), eq(true), any())).thenThrow(new BusinessException("配置不存在"));
        when(runMapper.update(isNull(), any())).thenReturn(1);
        commitApproval();
        pending.remove().run();

        assertFailureUpdated();
    }

    @Test
    void rejectedSubmissionFinalizesRunAsFailed() {
        reject = true;
        when(runMapper.update(isNull(), any())).thenReturn(1);
        commitApproval();

        assertTrue(pending.isEmpty());
        verifyNoInteractions(runner);
        assertFailureUpdated();
    }

    private void commitApproval() {
        transaction.executeWithoutResult(status -> {
            context.publishEvent(approval);
            assertTrue(pending.isEmpty());
            verifyNoInteractions(runner, notifications, runMapper);
        });
    }

    private void assertFailureUpdated() {
        ArgumentCaptor<LambdaUpdateWrapper<AiAgentRun>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(runMapper).update(isNull(), update.capture());
        var wrapper = update.getValue();
        wrapper.getSqlSegment();
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AiAgentRun.STATUS_RUNNING));
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AiAgentRun.STATUS_FAILED));
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
