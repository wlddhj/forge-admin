import { request } from '@/utils/request'
import type { BotId } from './bot'

/** 来自当前租户仍可使用的业务定义。maxRank 为 0 时从 lists 选择固定的只读列表。 */
export interface DraftSource {
  code: string
  name: string
  profile: {
    scope: string
    maxRank: number
    lists: { code: string; label: string }[]
    example: string
  }
}

/** 只读范围与输出规则。排名阈值单位为件，留空时两个阈值均传 null。 */
export interface DraftRules {
  topN: number | null
  attention: number | null
  critical: number | null
  tools: string[]
  focus: string
  title: string
  overview: boolean
  details: boolean
  advice: boolean
}

/** 草稿没有可调度编码。新建及复制使用修订号 0，保存后仅返回独立草稿编号。 */
export interface DraftInput {
  name: string
  description: string
  sourceCode: string
  revision: number
  rules: DraftRules
}

/** 租户内的摘要，不包含分析正文。updateTime 为秒级时间戳。 */
export interface DraftSummary extends Omit<DraftInput, 'rules'> {
  id: BotId
  updateTime: number
}

/** 向导权限与列表来自同一次请求。来源为空时不可新建。 */
export interface DraftPage {
  sources: DraftSource[]
  list: DraftSummary[]
  total: number
}

const base = '/ai/automation/template-drafts'

/** 仅管理租户模板草稿。切换身份时中止未完成的请求，避免跨会话回填和写入重放。 */
export const draftApi = {
  /** 根据名称分页读取草稿和已适配的只读来源。 */
  list: (keyword: string, pageNum: number, pageSize: number, signal: AbortSignal) =>
    request.get<DraftPage>(base, { params: { keyword, pageNum, pageSize }, signal, silent: true }).then(r => r.data),
  /** 查看、复制与编辑前按编号重新读取正文和修订号。 */
  detail: (id: BotId, signal: AbortSignal) =>
    request.get<DraftInput>(base + '/' + id, { signal, silent: true }).then(r => r.data),
  /** 不传编号时新增。仅编辑原稿传编号，失败后不自动覆盖最新修订。 */
  save: (id: BotId | undefined, input: DraftInput, signal: AbortSignal) =>
    (id == null ? request.post<BotId>(base, input, { signal, silent: true })
      : request.put<BotId>(base + '/' + id, input, { signal, silent: true })).then(r => r.data),
  /** 删除本次确认的修订。 */
  remove: (row: DraftSummary, signal: AbortSignal) =>
    request.delete<void>(base + '/' + row.id, { params: { revision: row.revision }, signal, silent: true })
}
