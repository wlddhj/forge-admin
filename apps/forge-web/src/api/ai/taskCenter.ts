import { request } from '@/utils/request'
import { createSSE, parseSSEData } from '@/utils/sse'
import type { BotCapabilities } from './bot'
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
  /** 业务任务类型。BOT 记录返回不可变的岗位模板编码，能力由后端按当前身份另行投影。 */
  taskType?: string | null
  capabilities?: BotCapabilities | null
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

/** 详情只接受来源和原记录编号，运行、待办及业务范围均由服务端解析。 */
export type TaskKey = Pick<TaskRow, 'source' | 'recordId'>

/** 序号在跨表事件中允许跳号，按字符串保留完整长整数。 */
export interface TaskEvent {
  sequence: string
  kind: string
  state?: string | null
  completed?: number | null
  total?: number | null
  stage?: string | null
  occurredAt: number
}

/** 同一任务窗口内可切换的执行尝试。 */
export type TaskAttempt = Pick<TaskRow, 'recordId' | 'attemptNo' | 'createdAt' | 'finishedAt' | 'state'>

/** reset 为真时替换整个事件窗口，其余时间只合并新增事件。除 events 外始终为最新快照。 */
export interface TaskDetail {
  row: TaskRow
  cursor: string
  reset: boolean
  truncated: boolean
  events: TaskEvent[]
  heartbeatAt?: number | null
  currentStep?: string | null
  attempts: TaskAttempt[]
  runIds: ScheduleId[]
  actions: { cancel: boolean; retry: boolean; draft: boolean; todoId?: ScheduleId | null; revision?: number | null }
}

/** 撤权与断线分开处理，撤权不允许继续保留或自动重放旧详情。 */
export interface TaskSubscription {
  update: (snapshot: TaskDetail) => void
  revoked: () => void
  end: (interrupted: boolean) => void
}

const path = (key: TaskKey) => `/ai/task-center/${key.source}/${key.recordId}`

/** 同一请求返回授权后的统计和当前页，不缓存任务或审批数据。 */
export const taskCenterApi = {
  list: (params: TaskCenterQuery, signal?: AbortSignal) =>
    request.get<TaskCenterPage>('/ai/task-center/list', { params, signal, silent: true }).then(r => r.data),

  /** 打开抽屉、手动刷新与重连补读，使用常规请求链路刷新登录令牌。 */
  detail: (key: TaskKey, after: string, signal: AbortSignal) =>
    request.get<TaskDetail>(path(key), { params: { after }, signal, silent: true }).then(r => r.data),

  /** 沿用登录及租户请求头。返回的清理函数在切换尝试、刷新、关闭或离开页面时调用。 */
  follow(key: TaskKey, after: string, callbacks: TaskSubscription) {
    const stream = createSSE()
    // 服务端 30 秒结束一轮。代理静默丢弃连接时也要触发补读，不能无限停在“实时更新中”。
    const timeout = setTimeout(() => {
      stream.abort()
      callbacks.end(true)
    }, 35_000)
    void stream.connectPost(path(key) + '/stream?after=' + encodeURIComponent(after), {}, {
      requireDoneFrame: true,
      onMessage(data) {
        const frame = parseSSEData<TaskDetail | { revoked: true }>(data)
        if (!frame || 'revoked' in frame) callbacks.revoked()
        else callbacks.update(frame)
      },
      onDone: () => callbacks.end(false),
      onError: () => callbacks.end(true)
    }).finally(() => clearTimeout(timeout))
    return () => {
      clearTimeout(timeout)
      stream.abort()
    }
  }
}
