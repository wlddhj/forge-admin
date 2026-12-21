package com.forge.modules.ai.dto.team;

import java.util.List;

/**
 * 一位团队成员的交付约定。按稳定的 Agent 编号关联，成员表重建或调整顺序不会转移接收权限。
 * @param agentId 当前团队成员的 Agent 编号
 * @param deliverable 交付要求，最多 100 字，会随分派展示给运行查看者
 * @param inputAgentIds 必需的上游成员编号，最多四名。空列表表示独立完成，不接收其他成员的汇报
 */
public record TeamTaskRule(Long agentId, String deliverable, List<Long> inputAgentIds) {}
