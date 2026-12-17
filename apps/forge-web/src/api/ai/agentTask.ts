import { request } from '@/utils/request'

/** 已注册任务类型及业务范围，可额外按业务对象键筛选。 */
export interface AgentTaskQuery {
  type: string
  scope: string
  subject?: string
}

/** 后台任务进度。ID 保留字符串精度，创建时间为毫秒时间戳。 */
export interface AgentTask {
  id: string
  type: string
  scope: string
  subject: string
  title: string
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'
  completed: number
  total: number
  message: string
  runId?: string | null
  createTime: number
}

export const agentTaskApi = {
  /** 查询本人在业务范围内的任务，取消只停止本次查询。 */
  list: (params: AgentTaskQuery, signal?: AbortSignal) =>
    request.get<AgentTask[]>('/ai/agent/task/list', { params, signal, silent: true }).then(res => res.data),

  /** 从任务中心按业务类型定位一条记录，服务端重新校验本人及对象权限。 */
  get: (id: string, type: string, signal?: AbortSignal) =>
    request.get<AgentTask>(`/ai/agent/task/${id}`, { params: { type }, signal }).then(res => res.data),

  /** 取消本人任务，原执行器之后返回的结果不会写回。 */
  cancel: (id: string) =>
    request.post<AgentTask>(`/ai/agent/task/${id}/cancel`).then(res => res.data),

  /** 重试原任务并保留已完成的工作项。 */
  retry: (id: string) =>
    request.post<AgentTask>(`/ai/agent/task/${id}/retry`).then(res => res.data),

  /** 按业务类型读取已完成的最终结果。 */
  result: <R>(id: string, signal?: AbortSignal) =>
    request.get<R>(`/ai/agent/task/${id}/result`, { signal }).then(res => res.data)
}
