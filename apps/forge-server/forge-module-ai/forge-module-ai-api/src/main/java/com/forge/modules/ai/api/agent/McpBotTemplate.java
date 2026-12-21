package com.forge.modules.ai.api.agent;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/** 使用版本锁定的服务身份预采样。模型不持有工具、凭据或个人上下文，结果仅负责人可见。 */
public interface McpBotTemplate<R> extends BotTemplate<McpBotTemplate.Inspection, R> {
    /** reference 为空表示该列表明确返回空数组，不能用来代替未授权或查询失败。 */
    record Item(String tool, String reference, String title) {}

    /** 仅保留受控资源标识和每项查询的最小投影，禁止保存原始响应。 */
    record Snapshot(String resource, List<Item> items) {
        public Snapshot { items = List.copyOf(items); }
    }

    /** 同时保留原始调度窗口和本次采样时间，重试不会改变窗口。 */
    record Inspection(RunGuard guard, Snapshot snapshot, LocalDateTime windowTime, LocalDateTime sampledAt) {}

    /** 岗位选择页展示的数据来源。 */
    String sourceName();

    /** 服务身份的全部授权必须在此范围内，模板声明不能扩大网关自身的准入范围。 */
    Set<String> supportedTools();

    @Override
    default RunGuard guard(Inspection input) { return input.guard(); }
}
