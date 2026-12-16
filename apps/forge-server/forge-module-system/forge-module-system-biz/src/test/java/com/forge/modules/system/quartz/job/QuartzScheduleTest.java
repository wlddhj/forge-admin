package com.forge.modules.system.quartz.job;

import com.forge.modules.system.entity.SysJob;
import com.forge.modules.system.job.JobHandler;
import com.forge.modules.system.quartz.service.JobLogService;
import com.forge.modules.system.quartz.service.JobNotifyService;
import com.forge.modules.system.service.SysJobService;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;
import org.quartz.Scheduler;
import org.quartz.SchedulerContext;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 实际 Quartz 分派路径，包括超时子线程与重试。其他处理器保留原 Map 签名。 */
class QuartzScheduleTest {
    @Test
    void retryUsesScheduledTimeAndOrdinaryHandlerKeepsOriginalParameters() throws Exception {
        var job = new SysJob();
        job.setId(871L);
        job.setInvokeTarget("handler.execute");
        job.setJobParams(Map.of("agentJobId", 3L));
        job.setTimeout(10);
        job.setRetryCount(1);
        job.setRetryInterval(0);
        var context = mock(JobExecutionContext.class);
        var scheduler = mock(Scheduler.class);
        var spring = mock(ApplicationContext.class);
        var services = new SchedulerContext();
        services.put("applicationContextKey", spring);
        when(scheduler.getContext()).thenReturn(services);
        when(context.getScheduler()).thenReturn(scheduler);
        when(context.getMergedJobDataMap()).thenReturn(QuartzJobExecution.createJobDataMap(job));
        var fire = Instant.parse("2026-12-16T01:00:00Z");
        when(context.getScheduledFireTime()).thenReturn(Date.from(fire));
        when(context.getFireTime()).thenReturn(Date.from(fire.plusSeconds(7)));
        when(spring.getBean(SysJobService.class)).thenReturn(mock(SysJobService.class));
        when(spring.getBean(JobLogService.class)).thenReturn(mock(JobLogService.class));
        when(spring.getBean(JobNotifyService.class)).thenReturn(mock(JobNotifyService.class));
        var timed = mock(JobHandler.Scheduled.class);
        when(spring.getBean("handler")).thenReturn(timed);
        doThrow(new IllegalStateException("首次提交失败")).doNothing().when(timed).executeAt(job.getJobParams(), 871L, fire);
        new QuartzJobExecution().execute(context);
        verify(timed, times(2)).executeAt(job.getJobParams(), 871L, fire);
        var original = mock(JobHandler.class);
        when(spring.getBean("handler")).thenReturn(original);
        new QuartzJobExecution().execute(context);
        verify(original).execute(job.getJobParams());
    }
}
