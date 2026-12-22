import { request } from '@/utils/request'

/** 仅包含选择流程需要的信息。部署编号按字符串传递，以免长整数丢失精度。 */
export interface ProcessCandidate {
  id: string
  key: string
  name: string
  version: number
  description?: string
}

/** 查找不创建流程实例，直接按名称或标识匹配时没有运行编号。 */
export interface ProcessMatches {
  candidates: ProcessCandidate[]
  runId?: string
  message: string
}

const path = '/workflow/process-definition/finder'

/** 仅接受本人的说明或待复核的部署编号，权限与可见范围由服务端判断。 */
export const processFinderApi = {
  /** 只在本人点击查找后提交说明，关闭时中止等待。 */
  find: (text: string, signal: AbortSignal) =>
    request.post<ProcessMatches>(path, { text }, { signal, silent: true, retainErrorData: true, timeout: 30000 })
      .then(res => res.data),
  /** 选中和返回重选时只复核已展示的部署，不再调用模型。 */
  check: (ids: string[], signal: AbortSignal) =>
    request.post<ProcessCandidate[]>(path + '/check', { ids }, { signal, silent: true }).then(res => res.data)
}
