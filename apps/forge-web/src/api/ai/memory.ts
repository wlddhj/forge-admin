import { request } from '@/utils/request'

/** 保留后端长整型标识，避免在来源运行编号上丢失精度。 */
export type MemoryId = number | string
/** 个人偏好仅本人可见，租户事实需要单独的发布权限。 */
export type MemoryScope = 'PERSONAL' | 'TENANT'
/** 首次读取默认为关闭、版本 0。 */
export interface MemorySetting {
  enabled: boolean
  revision: number
}

/** 运行和普通回复主键分别计数。手动新增或发布租户事实时两者都为空。 */
export interface MemorySource {
  sourceRunId?: MemoryId | null
  sourceReplyId?: MemoryId | null
}

/** 管理条目。过期和修改时间均为秒级时间戳。 */
export interface MemoryEntry extends MemorySource {
  id: MemoryId
  scopeType: MemoryScope
  keyword: string
  content: string
  expireTime: number
  expired: boolean
  revision: number
  updateTime: number
}

/** 本轮问答的 AI 建议。未提取到可复用偏好时，两项均为空。 */
export interface MemorySuggestion {
  content: string
  keyword: string
}

/** 点击确认时提交。validDays 从本次确认重新起算，来源只在新建个人偏好时可选。 */
export interface MemoryInput extends MemorySource {
  keyword: string
  content: string
  validDays: number
  revision: number
  confirmed: boolean
}

/** 本人历史不含正文。创建时间为秒级时间戳。 */
export interface MemoryActivity {
  id: MemoryId
  actionType: string
  memoryId: MemoryId | null
  scopeType: MemoryScope | null
  revision: number | null
  runId: MemoryId | null
  replyId: MemoryId | null
  createTime: number
}

type Page<T> = { list: T[]; total: number | string }
const base = '/ai/memory'

/** 所有接口按登录账号与当前操作租户隔离，前端不传所有者编号。 */
export const memoryApi = {
  /** 获取本人在当前租户的召回开关。 */
  setting: () => request.get<MemorySetting>(base + '/setting').then(r => r.data),
  /** 按版本变更召回设置。退出后保留个人条目。 */
  toggle: (input: MemorySetting) => request.put<MemorySetting>(base + '/setting', input).then(r => r.data),
  /** 分页查看指定范围已保存的条目。 */
  list: (scope: MemoryScope, pageNum: number, pageSize: number) =>
    request.get<Page<MemoryEntry>>(base + '/list', { params: { scope, pageNum, pageSize } }).then(r => r.data),
  /** 获取本人的采纳和使用历史。 */
  history: (pageNum: number, pageSize: number) =>
    request.get<Page<MemoryActivity>>(base + '/history', { params: { pageNum, pageSize } }).then(r => r.data),
  /** 按运行编号提取个人偏好。错误由弹窗就地提示，关闭后不再弹出延迟的失败消息。 */
  suggest: (runId: MemoryId) =>
    request.post<MemorySuggestion>(base + '/suggest/' + runId, undefined, { silent: true }).then(r => r.data),
  /** 仅提交普通对话回复主键，由后端核对原问题与回答。生成失败时由弹窗提示。 */
  suggestReply: (replyId: MemoryId) =>
    request.post<MemorySuggestion>(base + '/suggest/reply/' + replyId, undefined, { silent: true }).then(r => r.data),
  /** 确认新条目或按原版本修正，不允许变更范围。 */
  save: (scope: MemoryScope, input: MemoryInput, id?: MemoryId) =>
    id == null ? request.post<MemoryId>(base + '/' + scope, input) : request.put<MemoryId>(base + '/' + scope + '/' + id, input),
  /** 删除已查看的版本，并使后续请求不再引用。 */
  remove: (entry: MemoryEntry) =>
    request.delete(base + '/' + entry.scopeType + '/' + entry.id, { params: { revision: entry.revision } })
}
