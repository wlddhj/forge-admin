import type { TeamMember, TeamTaskRule } from '@/api/ai/agentTeam'

/**
 * 成员行与交接约定按 Agent 编号对齐。删除后不把原成员的权限转给同一行的新成员。
 * 已被其他人引用的来源保留待修复，避免保存时静默取消必需输入。
 */
export function alignTaskPlan(members: TeamMember[], rules: TeamTaskRule[]): TeamTaskRule[] {
  const previous = new Map(rules.map(rule => [String(rule.agentId), rule]))
  const current = new Map(members.filter(item => item.agentId).map(item => [String(item.agentId), item.agentId]))
  return Array.from(current, ([key, agentId]) => previous.get(key) ?? { agentId, deliverable: '', inputAgentIds: [] })
}

/** 按每位成员和其全部必需来源估算调度轮次下限。共享来源去重，每批至多 8 项，最后留一轮总结。 */
export function checkTaskPlan(rules: TeamTaskRule[], maxRounds: number): { error?: string; minimum?: number } {
  if (!rules.length) return { error: '请先添加成员并选择 Agent' }
  const ids = new Set(rules.map(rule => String(rule.agentId)))
  if (ids.size !== rules.length) return { error: '同一成员只能配置一次分工' }
  for (const rule of rules) {
    const inputs = rule.inputAgentIds.map(String)
    if (inputs.some(key => !ids.has(key))) return { error: '接收来源已离队，请移除失效来源或重新选择' }
    if (inputs.length > 4 || new Set(inputs).size !== inputs.length || inputs.includes(String(rule.agentId))) {
      return { error: '请选择最多 4 位不重复的其他成员' }
    }
  }
  const required = new Map<string, Set<string>>()
  let minimum = 2
  while (required.size < rules.length) {
    const before = required.size
    for (const rule of rules) {
      const key = String(rule.agentId)
      if (required.has(key) || !rule.inputAgentIds.every(id => required.has(String(id)))) continue
      const members = new Set([key])
      for (const source of rule.inputAgentIds) required.get(String(source))?.forEach(id => members.add(id))
      required.set(key, members)
      minimum = Math.max(minimum, Math.ceil(members.size / 8) + 1)
    }
    if (required.size === before) return { error: '成员交接存在循环依赖，请调整接收来源' }
  }
  if (minimum > maxRounds) return { minimum, error: `当前分工至少需要 ${minimum} 轮调度，请提高轮次上限` }
  if (rules.some(rule => !rule.deliverable.trim() || rule.deliverable.length > 100)) {
    return { minimum, error: '请为每位成员填写 1 至 100 字的交付要求' }
  }
  return { minimum }
}
