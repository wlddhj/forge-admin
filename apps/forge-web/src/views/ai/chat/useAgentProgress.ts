import { onUnmounted, ref, watch, type ComputedRef } from 'vue'
import { getAgentChatProgress, getAgentRun, type AgentEventFrame, type AgentRun, type ChatApprovalState, type ChatIssue } from '@/api/ai/agent'
import { useWebSocket } from '@/composables/useWebSocket'
import { recordAgentStep, type AgentStep, type ReplyState } from './agentProgress'

/** 一轮对话的用户消息或回复。每条回复独立持有展示步骤，跨节点只按原运行号关联。 */
export interface AgentSessionItem {
  runId?: string | number
  /** 记录本轮目标，切换输入区的团队选择不会改变已发送的气泡。 */
  team?: boolean
  role: 'user' | 'assistant'
  content: string
  images?: string[]
  steps: AgentStep[]
  answer: string
  status: ReplyState
  approvalNotice?: string
  /** true 表示用户问题来自历史摘要，达到存储上限时须重新输入。 */
  archived?: boolean
  issue?: ChatIssue
  retryOfRunId?: string | number
  retryRunId?: string | number
  /** 只保留最近的待办编号和结论，参数预览仅保存在待确认卡片内。 */
  approval?: ChatApprovalState
  syncing?: boolean
  history?: 'idle' | 'loading' | 'loaded' | 'error'
}

const finished = (reply: AgentSessionItem) => reply.status === 'DONE' || reply.status === 'FAILED'
const matches = (reply: AgentSessionItem, id: unknown) => reply.runId != null && String(reply.runId) === String(id)

/**
 * 合并对话流、审批恢复推送和只读补录。切换会话时替换 agentSessions 数组即可使旧请求失效。
 * 仅调用只读查询，断线和刷新都不会重新提交对话。
 */
export function useAgentProgress(canRead: ComputedRef<boolean>, scroll: () => void) {
  const agentSessions = ref<AgentSessionItem[]>([])
  const timers = new Map<AgentSessionItem, number>()
  let disposed = false
  const current = (reply: AgentSessionItem) => !disposed && agentSessions.value.includes(reply)
  const clear = () => {
    timers.forEach(timer => window.clearTimeout(timer))
    timers.clear()
  }
  watch(agentSessions, clear, { flush: 'sync' })

  /** 展开历史或结束轮询时补齐缺失步骤。补录失败不覆盖已收到的回答和实时卡片。 */
  async function loadProgress(reply: AgentSessionItem) {
    if (!current(reply) || !canRead.value || !reply.runId || reply.history === 'loading') return
    const inFlight = !finished(reply)
    reply.history = 'loading'
    try {
      const frames = await getAgentChatProgress(reply.runId)
      if (!current(reply)) return
      if (!canRead.value) {
        reply.history = 'error'
        return
      }
      for (const frame of frames) {
        if (matches(reply, frame.data?.runId)) recordAgentStep(reply.steps, frame)
      }
      reply.history = 'loaded'
    } catch {
      if (current(reply)) reply.history = 'error'
    }
    // 用户展开历史期间审批刚好完成，先前的查询可能只读到待办。终态再读一次以补齐新的归档。
    if (inFlight && current(reply) && finished(reply)) await loadProgress(reply)
  }

  /** 同一运行可能连续提审，旧轮询和跨节点重复通知不能覆盖新待办或把已办状态退回待审批。 */
  function acceptApproval(reply: AgentSessionItem, next: ChatApprovalState) {
    if (!matches(reply, next.runId) || !/^[1-9]\d*$/.test(next.todoId)) return false
    const prev = reply.approval
    if (prev) {
      const before = prev.todoId
      const after = next.todoId
      if (after.length < before.length || (after.length === before.length && after < before)) return false
      if (after === before && prev.status !== 'PENDING' && prev.status !== next.status) return false
    }
    reply.approval = next
    return true
  }

  /** 卡片只报告已办理结果，原恢复队列负责继续执行。轮询停止过的长待办在此重新开始只读同步。 */
  function approvalDecided(reply: AgentSessionItem, decision: ChatApprovalState) {
    if (!current(reply) || !canRead.value || decision.status === 'PENDING' || !acceptApproval(reply, decision)) return
    if (finished(reply)) return
    reply.status = 'RUNNING'
    reply.syncing = false
    reply.approvalNotice = undefined
    follow(reply, true)
    scroll()
  }

  function applyRun(reply: AgentSessionItem, run: AgentRun) {
    if (!current(reply) || !canRead.value || (run.id != null && !matches(reply, run.id))) return
    const previous = reply.approval?.todoId
    if (run.chatApproval && !acceptApproval(reply, run.chatApproval)) return
    if (finished(reply)) return
    if (run.status === 'WAITING_APPROVAL' && reply.approval && reply.approval.status !== 'PENDING') return
    reply.issue = run.chatIssue || undefined
    reply.retryOfRunId = run.retryOfRunId ?? undefined
    if (run.status === 'SUCCEEDED') {
      reply.status = 'DONE'
      reply.answer = run.finalAnswer || reply.answer
    } else if (['FAILED', 'CANCELLED', 'INVALID_OUTPUT'].includes(run.status)) {
      reply.status = 'FAILED'
      reply.answer = run.status === 'CANCELLED' ? '本次运行已取消' : '本次运行未能完成'
    } else if (run.status === 'RUNNING' && reply.status === 'WAITING') {
      reply.status = 'RUNNING'
      reply.approvalNotice = run.chatApproval ? undefined : '人工审批已处理，正在更新执行结果…'
    } else if (run.status === 'WAITING_APPROVAL') {
      // 核对参数、填写意见或浏览旧消息时，连续相同的等待状态不应反复把用户拉到会话底部。
      if (reply.status === 'WAITING' && previous === reply.approval?.todoId) return
      reply.status = 'WAITING'
      reply.syncing = false
      reply.approvalNotice = undefined
      // 断线期间可能已完成其他分派。轮询首次发现新待办时补读一次，未展开的历史仍按需读取。
      if (reply.team && reply.history !== 'idle') void loadProgress(reply)
    }
    if (finished(reply)) {
      reply.syncing = false
      reply.approvalNotice = undefined
    }
    scroll()
  }

  // 同一气泡仅一个串行轮询。完成帧可能先到，仍补读一次，避免漏掉另一节点已经归档的工具结果。
  function follow(reply: AgentSessionItem, immediate = false) {
    const id = reply.runId
    if (!id || timers.has(reply) || !canRead.value) return
    let attempts = 0
    let failures = 0
    const poll = async () => {
      if (!current(reply)) return
      // 另一个页面办理后，完成推送可能先于轮询。补读审批结论，但不覆盖已收到的终态与回答。
      if ((!finished(reply) || reply.approval?.status === 'PENDING') && canRead.value) {
        try {
          applyRun(reply, await getAgentRun(id, true))
          failures = 0
        } catch {
          // 网络中断、运行已清理或失去查询资格时限制连续失败次数。
          failures++
        }
      }
      if (!current(reply)) return
      if (!finished(reply) && canRead.value && failures < 3 && ++attempts < 300) {
        timers.set(reply, window.setTimeout(poll, 3000))
        return
      }
      timers.delete(reply)
      reply.syncing = false
      if (finished(reply)) await loadProgress(reply)
      else if (reply.status === 'RUNNING') {
        reply.approvalNotice = undefined
        reply.status = 'LOST'
      }
    }
    timers.set(reply, window.setTimeout(poll, immediate ? 0 : 3000))
  }

  function applyAgentFrame(reply: AgentSessionItem, frame: AgentEventFrame) {
    if (!current(reply) || finished(reply)) return
    const data = frame.data || {}
    const id = data.runId
    if (typeof id === 'string' || typeof id === 'number') {
      if (reply.runId != null && !matches(reply, id)) return
      reply.runId = id
    }
    if (frame.event === 'THOUGHT' || frame.event === 'REASONING') return
    // 审批暂停时可能迟收到另一个专家的步骤或专家池收尾。合并旧序号，不据此撤掉等待状态。
    if (reply.team && reply.status === 'WAITING' && Number(data.seq) <= reply.steps[reply.steps.length - 1]?.seq) {
      recordAgentStep(reply.steps, frame)
      return
    }
    if (frame.event === 'APPROVAL_REQUIRED' && reply.runId && data.todoId != null
      && !acceptApproval(reply, { runId: String(reply.runId), todoId: String(data.todoId), status: 'PENDING' })) return
    reply.approvalNotice = undefined
    reply.syncing = false
    if (frame.event === 'FINAL') {
      reply.answer = String(data.answer ?? reply.answer)
      reply.status = 'DONE'
    } else if (frame.event === 'ERROR') {
      // 错误帧可能在首个运行编号之前到达。未知码只显示通用提示，不能用原始报错当回答。
      const code = data.failureCode
      if (code === 'ACCESS_DENIED' || code === 'TIMEOUT' || code === 'MODEL_ERROR' || code === 'DUPLICATE'
        || code === 'REFUSED' || code === 'UNCERTAIN') reply.issue = code
      reply.status = 'FAILED'
      reply.answer ||= reply.issue === 'DUPLICATE' ? '本轮已有重试记录，请刷新会话查看。'
        : reply.issue === 'REFUSED' ? '本次请求未受理，请检查当前目标和输入。'
          : reply.issue === 'ACCESS_DENIED' ? '当前权限或目标已变化，请核对授权。' : '本次运行未能完成'
    } else if (frame.event === 'APPROVAL_REQUIRED') {
      reply.status = 'WAITING'
      follow(reply)
    } else {
      reply.status = 'RUNNING'
      if (frame.event === 'CONTENT') reply.answer += String(data.delta ?? '')
      else recordAgentStep(reply.steps, frame)
    }
    scroll()
  }

  /** 未收到结束事件时，只在已知原运行且仍有查询权限时同步。没有运行编号不能按时间猜测。 */
  function streamClosed(reply: AgentSessionItem) {
    if (!current(reply) || reply.status !== 'RUNNING' || timers.has(reply)) return
    if (!reply.runId || !canRead.value) {
      reply.status = 'LOST'
      return
    }
    reply.syncing = true
    follow(reply, true)
  }

  /** 仅对已知编号重新同步，沿用原轮询定时器，永不重发问题。 */
  function refreshRun(reply: AgentSessionItem) {
    if (!current(reply) || !canRead.value || !reply.runId || reply.status !== 'LOST') return
    reply.status = 'RUNNING'
    reply.syncing = true
    follow(reply, true)
  }

  const { onNotification } = useWebSocket()
  const unsubscribe = onNotification(async notice => {
    if (!notice.relatedId || !canRead.value) return
    const reply = agentSessions.value.find(item => item.role === 'assistant' && !finished(item) && matches(item, notice.relatedId))
    if (!reply) return
    if (notice.type === 'AGENT_RUN_STATUS' && reply.status === 'WAITING') {
      // 通知本身没有待办编号。连续提审时前一轮通知可能迟到，先查原运行，不能据此撤掉下一张卡片。
      if (reply.approval) {
        try {
          applyRun(reply, await getAgentRun(notice.relatedId, true))
        } catch { /* 保持原卡片，等待下一次轮询 */ }
        return
      }
      reply.status = 'RUNNING'
      reply.approvalNotice = '人工审批已处理，正在更新执行结果…'
      scroll()
    } else if (notice.type === 'AGENT_RUN_EVENT') {
      try {
        const frame = JSON.parse(notice.content || '') as AgentEventFrame
        if (frame?.event) applyAgentFrame(reply, frame)
      } catch { /* 不完整的通知由轮询补录 */ }
    } else if (notice.type === 'AGENT_RUN') {
      try {
        applyRun(reply, await getAgentRun(notice.relatedId, true))
      } catch { /* 保留原轮询 */ }
    }
  })
  onUnmounted(() => {
    disposed = true
    unsubscribe()
    clear()
  })
  return { agentSessions, applyAgentFrame, follow, streamClosed, loadProgress, approvalDecided, refreshRun }
}
