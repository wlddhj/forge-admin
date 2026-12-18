import type { AgentEventFrame, AgentRunStep } from '@/api/ai/agent'

/**
 * 审批可能由另一节点恢复，发起页只能收到部分实时事件。按运行内的步骤序号补齐缺失的结束帧，
 * 保留已有的流式详情，补录时只展示状态与耗时，不把持久化的工具参数或外部响应重新写进对话。
 */
export function restoreAgentSteps(frames: AgentEventFrame[], steps: AgentRunStep[]): AgentEventFrame[] {
  const result = frames.slice()
  const finished = new Set(frames
    .filter(frame => frame.event === 'STEP_END' || frame.event === 'TOOL_RESULT')
    .map(frame => Number(frame.data.seq)))
  for (const step of steps) {
    const seq = Number(step.seq)
    if (!Number.isSafeInteger(seq) || seq <= 0 || finished.has(seq)) continue
    finished.add(seq)
    const tool = step.stepType === 'TOOL'
    const start = frames.find(frame => frame.event === 'STEP_START' && Number(frame.data.seq) === seq)
    const frame: AgentEventFrame = {
      event: tool ? 'TOOL_RESULT' : 'STEP_END',
      node: step.nodeName,
      name: tool ? step.toolName || '工具' : start?.name || '',
      data: {
        seq, status: step.status, durationMs: step.durationMs,
        error: step.errorMsg === 'ACCESS_DENIED' ? '权限不足或工具已关闭' : undefined
      }
    }
    const next = result.findIndex(item => Number(item.data.seq) > seq)
    result.splice(next < 0 ? result.length : next, 0, frame)
  }
  return result
}
