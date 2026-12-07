package com.forge.modules.ai.api.agent;

import java.util.Map;

/** 可订阅的运行事件。data 只包含对应场景允许对调用方展示的字段。 */
public record AgentRunEvent(String type, String node, String name, Map<String, Object> data) {
}
