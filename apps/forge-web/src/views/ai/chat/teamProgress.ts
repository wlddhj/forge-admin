import type { AgentStep } from './agentProgress'

/** 单次分派。steps 只含该成员本次执行的步骤，按运行内序号排列，允许同一成员出现多次。 */
export interface TeamAssignment {
  number: number
  name: string
  deliverable?: string
  /** 已实际交接的本轮上游名称与位置，缺失成员记录时只显示位置。 */
  received?: string[]
  steps: AgentStep[]
  tools: number
  reported: boolean
  rejected: boolean
  skipped: boolean
  failed: boolean
}

/** 主管的一轮调度。审批继续时专家池重新开始，任务仍归属原轮次。 */
export interface TeamRound {
  seq: number
  round: number
  supervisor?: AgentStep
  pool?: AgentStep
  tasks: TeamAssignment[]
}

/**
 * 输入是当前回复按 seq 去重、排序后的展示步骤。只按服务器分派位置分组，禁止用相邻步骤或同名成员补全旧记录。
 * 单 Agent、图片理解、总结和缺失归属的历史步骤继续沿用原时间线。
 */
export function teamProgress(steps: AgentStep[]) {
  const items: (AgentStep | TeamRound)[] = []
  const rounds = new Map<number, TeamRound>()
  const assignments = new Map<string, TeamAssignment>()
  for (const step of steps) {
    if (!step.round || (!step.assignment && step.node !== 'supervisor' && step.node !== 'expert_pool')) {
      items.push(step)
      continue
    }
    let round = rounds.get(step.round)
    if (!round) {
      round = { seq: step.seq, round: step.round, tasks: [] }
      rounds.set(step.round, round)
      items.push(round)
    }
    if (!step.assignment) {
      if (step.node === 'supervisor') round.supervisor = step
      else round.pool = step
      continue
    }
    const key = step.round + '/' + step.assignment
    let task = assignments.get(key)
    if (!task) {
      task = { number: step.assignment, name: step.expert || '团队成员', steps: [], tools: 0,
        reported: false, rejected: false, skipped: false, failed: false }
      assignments.set(key, task)
      round.tasks.push(task)
    }
    if (step.node === 'supervisor') {
      task.deliverable = step.deliverable
      continue
    }
    if (step.node === 'expert_handoff' && step.state === 'SUCCEEDED') {
      task.received = step.sources?.map(source => {
        const name = assignments.get(source.round + '/' + source.assignment)?.name
        return '第 ' + source.round + ' 轮 #' + source.assignment + (name ? ' ' + name : '')
      })
    }
    task.steps.push(step)
    if (step.tool) task.tools++
    if (step.state === 'FAILED') task.failed = true
    if (step.state === 'SKIPPED') task.skipped = true
    if (step.approval === 'REJECTED') task.rejected = true
    // 被驳回或跳过的专家也会走汇报节点。只统计实际交付的汇报，不以整轮成功替代成员结果。
    if (step.node === 'expert_report' && step.state === 'SUCCEEDED' && step.delivered !== false
      && !task.rejected && !task.skipped) task.reported = true
  }
  for (const round of rounds.values()) {
    round.tasks.sort((a, b) => a.number - b.number)
    // 主管达到轮次上限时可能已生成分派队列，但专家池不会启动。
    if (round.supervisor?.state === 'SKIPPED' && !round.pool) {
      for (const task of round.tasks) if (!task.steps.length) task.skipped = true
    }
  }
  const tasks = [...assignments.values()]
  return { items, team: rounds.size > 0, total: tasks.length, reported: tasks.filter(t => t.reported).length,
    waiting: tasks.filter(t => t.steps[t.steps.length - 1]?.node === 'expert_approval').length }
}
