package com.forge.modules.ai.dto.response;

import java.util.Map;

/**
 * 本人对话已归档的结束事件，与对话流共用结构。data 中 runId 为十进制字符串，seq 为运行内序号，
 * durationMs 和 firstDeltaMs 均为毫秒，缺失时不估算。不包含原始步骤输入、输出或异常。
 */
public record AgentProgressFrame(String event, String node, String name, Map<String, Object> data) {}
