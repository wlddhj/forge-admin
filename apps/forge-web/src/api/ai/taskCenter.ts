import { request } from '@/utils/request'
import type { ScheduleId } from './schedule'

/** 切换视图只改变列表范围，角标始终按相同的来源、状态和日期统计。 */
export type TaskView = 'MINE' | 'PENDING' | 'RUNNING' | 'FAILED' | 'COMPLETED' | 'SCHEDULED'
export type TaskSource = 'TASK' | 'JOB' | 'BOT' | 'AGENT' | 'TEAM' | 'TODO'

export interface TaskCenterQuery {
  view: TaskView
  source?: string
  state?: string
  /** 提交日期，包含结束当日。 */
  startDate?: string
  endDate?: string
  pageNum: number
  pageSize: number
}

/** 来源与原编号共同定位任务。runId 仅在服务端判定可打开明细时返回。 */
export interface TaskRow {
  source: TaskSource
  recordId: ScheduleId
  title: string
  state: string
  stage?: string | null
  createdAt: number
  finishedAt?: number | null
  completed?: number | null
  total?: number | null
  taskType?: string | null
  scopeKey?: string | null
  subjectKey?: string | null
  /** 岗位或定时任务主键。只与本行所属来源和执行记录配合使用。 */
  targetId?: ScheduleId | null
  windowTime?: number | null
  attemptNo?: number | null
  triggerType?: 'SCHEDULE' | 'MANUAL' | 'RETRY' | null
  runId?: ScheduleId | null
}

export interface TaskCenterPage {
  records: TaskRow[]
  counts: Record<Lowercase<TaskView>, number>
  total: number
}

/** 同一请求返回授权后的统计和当前页，不缓存任务或审批数据。 */
export const taskCenterApi = {
  list: (params: TaskCenterQuery, signal?: AbortSignal) =>
    request.get<TaskCenterPage>('/ai/task-center/list', { params, signal, silent: true }).then(r => r.data)
}
