import type { TaskRow, TaskView } from '@/api/ai/taskCenter'
import { GITHUB_PROJECT } from '../bot/projectAccess'

/** 角标按同一筛选条件读取，任务可能同时出现在本人、状态和调度视图。 */
export const views: { id: TaskView; label: string; hint: string }[] = [
  { id: 'MINE', label: '我的任务', hint: '本人提交的业务任务、负责的 BOT 和独立运行' },
  { id: 'PENDING', label: '待我审批', hint: '按可办理的待办计数，点击前往原待办页确认' },
  { id: 'RUNNING', label: '正在执行', hint: '包括排队中和执行中的任务' },
  { id: 'FAILED', label: '执行失败', hint: '包括执行失败和结果未通过校验的任务' },
  { id: 'COMPLETED', label: '已完成', hint: '仅显示已成功结束的任务' },
  { id: 'SCHEDULED', label: '定时执行记录', hint: '租户定时任务与本人 BOT 的执行记录，同一窗口的重试按尝试号区分' }
]

/** 仅依赖服务端固定的来源与模板，不从用户可编辑的任务名称猜测查询范围。 */
export function isProjectInspection(row: TaskRow) {
  return row.source === 'BOT' && row.taskType === GITHUB_PROJECT
}

/** 租户任务始终无个人身份，即使本次由用户手动触发。 */
export function actor(source: TaskRow['source']) {
  if (source === 'JOB') return '无登录用户'
  if (source === 'BOT') return '本人负责'
  if (source === 'TODO') return '本人审批'
  return '本人'
}

/** 只有已知工作总量时才展示比例，保留原始完成数，不根据时间推测进度。 */
export function progress(row: TaskRow) {
  return row.completed != null && row.total && row.total > 0
    ? Math.min(100, Math.max(0, Math.round(row.completed * 100 / row.total))) : undefined
}

/** 计算从提交到实际结束或本次刷新的耗时，兼容项目接口的秒、毫秒时间戳。 */
export function elapsed(row: TaskRow, asOf: number) {
  const millis = (value: number) => Number(value) * (Number(value) < 20_000_000_000 ? 1000 : 1)
  const active = ['RUNNING', 'QUEUED', 'WAITING_APPROVAL'].includes(row.state)
  if (!row.createdAt || (!row.finishedAt && !active)) return '—'
  const seconds = Math.floor(((row.finishedAt ? millis(row.finishedAt) : asOf) - millis(row.createdAt)) / 1000)
  if (!Number.isFinite(seconds) || seconds < 0) return '—'
  if (seconds < 60) return seconds + ' 秒'
  if (seconds < 3600) return Math.floor(seconds / 60) + ' 分 ' + seconds % 60 + ' 秒'
  return Math.floor(seconds / 3600) + ' 小时 ' + Math.floor(seconds % 3600 / 60) + ' 分'
}
