package com.forge.modules.ai.agent.task;

import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import com.forge.modules.ai.dto.agent.TaskCenter.Source;
import com.forge.modules.ai.dto.agent.TaskDetail.Snapshot;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.Semaphore;

/** 详情抽屉的短时 SSE 订阅。实例内限制并发，不占用任务执行、续租线程或长事务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskDetailStream {
    private static final Set<String> LIVE = Set.of("QUEUED", "RUNNING", "WAITING_APPROVAL");
    private final Semaphore slots = new Semaphore(64);
    private final JobAccess jobs;
    private final TenantProperties tenants;
    private final TenantApi tenantApi;
    private final AgentTaskActor actor;
    private final TaskDetailService details;

    /** 只捕获用户与租户编号。连接最多持续约 24 秒，正常结束后由客户端携带新令牌和游标续订。 */
    public SseEmitter open(Source source, long id, String after) {
        var reader = jobs.reader();
        if (!slots.tryAcquire()) throw new BusinessException(429, "当前订阅较多，请稍后刷新");
        var emitter = new SseEmitter(30_000L);
        var worker = Thread.ofVirtual().inheritInheritableThreadLocals(false).name("task-detail").unstarted(() -> {
            try {
                follow(emitter, reader, source, id, after);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalStateException closed) {
                // 浏览器离开页面或代理关闭连接，容器负责结束异步请求。
            } catch (RuntimeException failure) {
                log.warn("任务进度订阅中断 source={} type={}", source, failure.getClass().getSimpleName());
                emitter.complete();
            } finally {
                slots.release();
            }
        });
        emitter.onCompletion(worker::interrupt);
        emitter.onTimeout(worker::interrupt);
        emitter.onError(error -> worker.interrupt());
        worker.start();
        return emitter;
    }

    /** 每次发送前重新加载可用账户、租户和实时权限。撤权帧不包含上一次快照或业务错误。 */
    private void follow(SseEmitter emitter, Reader reader, Source source, long id, String after)
            throws InterruptedException, IOException {
        Snapshot previous = null;
        for (int i = 0; i < 12; i++) {
            String cursor = previous == null ? after : previous.cursor();
            Snapshot next;
            try {
                next = ScheduleDispatcher.isolated(reader.tenantId(), () -> {
                    if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(reader.tenantId());
                    actor.restore(reader.userId(), reader.tenantId(), "ai:task-center:query");
                    return details.read(source, id, cursor);
                });
            } catch (BusinessException denied) {
                emitter.send(SseEmitter.event().data("{\"revoked\":true}"));
                emitter.complete();
                return;
            }
            if (previous == null || !next.equals(previous)) {
                emitter.send(SseEmitter.event().id(next.cursor()).data(next, MediaType.APPLICATION_JSON));
            } else {
                emitter.send(SseEmitter.event().comment("keepalive"));
            }
            previous = next;
            if (!LIVE.contains(next.row().state())) break;
            Thread.sleep(2_000L);
        }
        emitter.send(SseEmitter.event().data("[DONE]"));
        emitter.complete();
    }
}
