package com.forge.modules.ai.dto.response;

import java.util.Map;

/**
 * 授权运行中已归档的步骤展示事件，与对话流共用结构。data 中 runId 为十进制字符串，seq 为运行内序号，
 * 团队的 round 和 assignment 分别是从 1 开始的调度轮次和轮内分派位置。approval 仅在实际恢复时给出决定。
 * 结构化分工附带交付要求 deliverable、同轮依赖序号 dependsOn、实际交接坐标 sources 与交付结果 delivered。
 * 依赖仅表示调度顺序，不表示已取得交付，不含上游结论。
 * 总结只投影结论、分歧、缺失和预算省略的条数，以及是否缺少逐条关联，证据按当前授权另行读取。
 * durationMs 和 firstDeltaMs 均为毫秒，缺失时不估算。不包含原始步骤输入、输出或异常。
 */
public record AgentProgressFrame(String event, String node, String name, Map<String, Object> data) {}
