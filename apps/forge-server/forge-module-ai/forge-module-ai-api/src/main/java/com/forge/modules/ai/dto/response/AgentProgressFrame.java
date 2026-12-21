package com.forge.modules.ai.dto.response;

import java.util.Map;

/**
 * 授权运行中已归档的步骤展示事件，与对话流共用结构。data 中 runId 为十进制字符串，seq 为运行内序号，
 * 团队的 round 和 assignment 分别是从 1 开始的调度轮次和轮内分派位置。approval 仅在实际恢复时给出决定。
 * durationMs 和 firstDeltaMs 均为毫秒，缺失时不估算。不包含原始步骤输入、输出或异常。
 */
public record AgentProgressFrame(String event, String node, String name, Map<String, Object> data) {}
