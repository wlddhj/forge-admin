import type { AgentEventFrame } from '@/api/ai/agent'

/** 对话气泡状态。LOST 表示进度暂不可知，不能据此断言工具失败。 */
export type ReplyState = 'RUNNING' | 'WAITING' | 'DONE' | 'FAILED' | 'LOST'

/** 每条回复独享的展示数据，耗时单位为毫秒。只接收显示字段，不缓存决策正文、参数或原始响应。 */
export interface AgentStep {
  seq: number
  node: string
  tool: boolean
  title: string
  expert?: string
  /** 团队主管轮次及该轮的分派位置，均从 1 起。成员名称仅用于展示。 */
  round?: number
  assignment?: number
  /** 专家池本次执行的并行上限。旧记录没有该字段。 */
  parallelism?: number
  /** 同一轮的依赖分派序号。收到接收成功记录前不能据此宣称已交接。 */
  dependsOn?: number[]
  /** 仅接收公开交付要求、分派坐标和交付结果，绝不保留交接正文。 */
  deliverable?: string
  sources?: { round: number; assignment: number }[]
  delivered?: boolean
  /** 这项交付来自原运行。总结节点只提示有恢复入口，提交前另行鉴权。 */
  reused?: boolean
  recoverable?: boolean
  /** 总结节点的归档统计。这里不保存结论和工具的关联，查看来源时按当前身份请求。 */
  synthesis?: { text: string; attention: boolean }
  /** 仅在该分派的检查点已收到审批结论时存在。 */
  approval?: 'APPROVED' | 'REJECTED'
  service?: string
  phase?: string
  state: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'SKIPPED' | 'INTERRUPTED' | 'UNKNOWN'
  /** 浏览器收到开始事件的时间戳（毫秒），仅用于执行中的等待提示。 */
  since: number
  durationMs?: number
  firstDeltaMs?: number
  cacheHit?: boolean
  matchCount?: number
  rowCount?: number
  textLength?: number
  denied?: boolean
  timeout?: boolean
}

const nodes: Record<string, string> = {
  multimodal: '图片理解', decision: '工具决策', approval: '人工确认', tools: '工具执行', summary: '总结回答',
  supervisor: '调度决策', expert_pool: '专家池', expert_decide: '专家决策', expert_tools: '专家工具执行',
  expert_approval: '专家人工确认', expert_resume: '审批结果', expert_report: '专家汇报', expert_handoff: '接收前置交付'
}

// 旧记录没有当时的工具标题。仅识别固定内置编码，不使用今天的 MCP 授权反推旧记录。
const builtins: Record<string, string> = {
  http_fetch: '网页读取', sql_query: '只读 SQL 查询', document_search: '文档检索',
  my_todos: '我的待办', workflow_backlog: '流程积压统计'
}
const label = (value: unknown) => typeof value === 'string' && value.trim() ? value.trim().slice(0, 100) : undefined
const integer = (value: unknown) => {
  if (typeof value !== 'number' && !(typeof value === 'string' && /^\d+$/.test(value))) return
  const n = Number(value)
  return Number.isSafeInteger(n) && n >= 0 ? n : undefined
}

/** 依赖来自原始分派序号，同一来源可有多项任务。无效引用整组舍弃。 */
function dependencySlots(value: unknown, self: number) {
  if (!Array.isArray(value) || !value.length || value.length > 7) return
  const slots = new Set<number>()
  for (const item of value) {
    const slot = integer(item)
    if (!slot || slot > 8 || slot === self || slots.has(slot)) return
    slots.add(slot)
  }
  return [...slots]
}

/** 同轮交接必须带有服务端冻结的依赖编号。旧记录仍只能引用此前轮次。 */
function sourcePositions(value: unknown, round: number, dependencies?: number[]) {
  if (!Array.isArray(value) || value.length > 8) return
  const remaining = new Set(dependencies)
  const refs: { round: number; assignment: number }[] = []
  for (const item of value) {
    const position = integer(item?.round)
    const slot = integer(item?.assignment)
    if (!position || !slot || slot > 8 || position > round || (position === round && !remaining.delete(slot))) return
    if (refs.some(ref => ref.round === position && ref.assignment === slot)) return
    refs.push({ round: position, assignment: slot })
  }
  return remaining.size ? undefined : refs
}

/** 只取服务端给出的汇总计数。旧记录和不完整的快照不能根据回答正文推断证据。 */
function synthesis(data: AgentEventFrame['data']) {
  const counts = [data.conclusions, data.conflicts, data.missing, data.omitted]
  if (!counts.every(n => typeof n === 'number' && Number.isInteger(n) && n >= 0 && n <= 240)) return
  const [conclusions, conflicts, missing, omitted] = counts as number[]
  const parts = []
  if (conclusions) parts.push(conclusions + ' 条结论')
  if (conflicts) parts.push(conflicts + ' 处分歧待核实')
  if (missing) parts.push(missing + ' 项缺失')
  if (omitted) parts.push(omitted + ' 项超出预算')
  if (data.unlinked === true) parts.push('未逐条关联来源')
  if (!parts.length) return
  return { text: parts.join(' · '), attention: !!(conflicts || missing || omitted || data.unlinked === true) }
}

/** 序号由运行分配。重复开始、乱序到达和跨节点补录都不能把结束卡片改回执行中。 */
export function recordAgentStep(steps: AgentStep[], frame: AgentEventFrame) {
  const { event, name, data } = frame
  const seq = integer(data?.seq)
  const tool = event === 'TOOL_CALL' || event === 'TOOL_PROGRESS' || event === 'TOOL_RESULT'
  if (!seq || (!tool && event !== 'STEP_START' && event !== 'STEP_END')) return
  const node = frame.node || ''
  // 工具节点末尾还会发出整批汇总。每次实际调用已有自己的卡片，汇总成功也不代表每项查询成功。
  if (!tool && (node === 'tools' || node === 'expert_tools') && data.status === 'SUCCESS') return
  const index = steps.findIndex(step => step.seq === seq)
  const previous = steps[index]
  if (previous && (previous.tool !== tool || previous.state !== 'RUNNING')) return
  const finished = event === 'STEP_END' || event === 'TOOL_RESULT'
  const state = !finished ? 'RUNNING' : data.status === 'SUCCESS' ? 'SUCCEEDED'
    : data.status === 'FAILED' || data.status === 'SKIPPED' || data.status === 'INTERRUPTED' ? data.status : 'UNKNOWN'
  const round = integer(data.round) || previous?.round
  const assignment = round ? integer(data.assignment) || previous?.assignment : undefined
  const dependencies = assignment ? dependencySlots(data.dependsOn, assignment) : undefined
  const title = tool
    ? label(data.toolTitle) || previous?.title || (Object.prototype.hasOwnProperty.call(builtins, name) ? builtins[name] : '工具调用')
    : (!round && label(name)) || previous?.title || (Object.prototype.hasOwnProperty.call(nodes, node) ? nodes[node] : '执行步骤')
  const step: AgentStep = {
    seq, tool, node, title, state, since: previous?.since ?? Date.now(),
    service: label(data.serviceCode) || previous?.service,
    expert: label(data.agentName) || previous?.expert,
    round, assignment,
    parallelism: node === 'expert_pool' && round ? integer(data.parallelism) || previous?.parallelism : undefined,
    dependsOn: node === 'supervisor' ? dependencies : undefined,
    deliverable: node === 'supervisor' && assignment ? label(data.deliverable) : undefined,
    sources: node === 'expert_handoff' && round && assignment ? sourcePositions(data.sources, round, dependencies) : undefined,
    delivered: node === 'expert_report' && typeof data.delivered === 'boolean' ? data.delivered : undefined,
    reused: node === 'expert_report' && data.reused === true,
    recoverable: node === 'summary' && data.recoverable === true,
    synthesis: node === 'summary' && state === 'SUCCEEDED' ? synthesis(data) : undefined,
    approval: node === 'expert_resume' && (data.approval === 'APPROVED' || data.approval === 'REJECTED')
      ? data.approval : undefined,
    phase: event === 'TOOL_CALL' ? previous?.phase : label(data.phase) || previous?.phase,
    durationMs: integer(data.durationMs), firstDeltaMs: integer(data.firstDeltaMs),
    matchCount: integer(data.matchCount), rowCount: integer(data.rowCount), textLength: integer(data.textLength),
    cacheHit: data.cacheHit === true,
    denied: data.failureCode === 'ACCESS_DENIED', timeout: data.failureCode === 'TIMEOUT'
  }
  if (previous) steps[index] = step
  else {
    const next = steps.findIndex(item => item.seq > seq)
    steps.splice(next < 0 ? steps.length : next, 0, step)
  }
}

/** 服务端最终耗时保留毫秒精度。未返回时不把缺失值显示为零。 */
export function stepDuration(ms: number) {
  return ms < 1000 ? ms + ' ms' : Number((ms / 1000).toFixed(3)) + ' 秒'
}
