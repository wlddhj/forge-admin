package com.forge.modules.ai.agent.schedule;

import com.forge.modules.ai.entity.ScheduleAttempt;

import java.time.LocalDateTime;
import java.util.List;

/** 调度来源。持久化与身份策略由各自业务维护，公共调度器只接触路由编号。 */
public interface ScheduleSource {
    /** 编号只在同一来源内唯一，不能接受客户端提供的租户。 */
    record Route(long tenantId, long targetId, long executionId, boolean expiryOnly) {
        /** 普通投递须先取得工作池线程。 */
        public Route(long tenantId, long targetId, long executionId) {
            this(tenantId, targetId, executionId, false);
        }

        /** 过期投递只能在短事务内收尾，持锁重读发现期限已延长时也禁止启动模型。 */
        public static Route candidate(long targetId, ScheduleAttempt row, LocalDateTime now) {
            return new Route(row.getTenantId(), targetId, row.getId(), ScheduleLifecycle.expired(row, now));
        }
    }

    /** 登记到期窗口。Quartz 等由外部时钟触发的来源无需主动补扫。 */
    default void registerDue() {}

    /** 仅返回排队或执行超时的候选路由。 */
    List<Route> pending();

    /** 在指定租户内原子领取并处理。仅收尾的路由不能领取，未领取到的候选直接退出。 */
    void process(Route route);
}
