import { request } from '@/utils/request'

/** 所有编号按字符串传递，保留完整的长整型精度。账期传上海自然月第一日。 */
export type BillScope = 'mine' | 'tenant'
export type CostTab = BillScope | 'board' | 'platform'
export type Dimension = 'modelId' | 'agentId' | 'botId' | 'jobId' | 'runId' | 'batchId' | 'taskId' | 'userId' | 'skill'
export interface CostFilter extends Partial<Record<Dimension, string>> {
  month: string
  pageNum: number
  pageSize: number
  source?: string
  state?: string
  usageType?: string
  unpriced?: boolean
}

/** 汇总仅累计实际 Token，未知费用按笔数单列。 */
export interface CostSummary {
  tenantId: string
  total: string
  actualCalls: string
  inputTokens: string
  outputTokens: string
  estimated: string
  missing: string
  spent: number
  held: number
  pending: string
  unpriced: string
}

/** 单次调用记录。reserved 是原始预留，amount 为空时不能展示为零元。 */
export interface CostCall {
  id: string
  callKey: string
  source: string
  userId: string
  modelId: string
  modelName: string
  agentId?: string
  teamId?: string
  runId?: string
  taskId?: string
  botId?: string
  jobId?: string
  executionId?: string
  attemptNo?: number
  batchId?: string
  skillRefs?: string
  priceVersion: string
  priceTime?: number
  inputPrice?: number
  outputPrice?: number
  inputTokens?: string
  outputTokens?: string
  usageType: string
  state: string
  reserved: number
  amount?: number
  isSuccess?: number
  durationMs?: string
  createTime: number
  sentTime?: number
  finishTime?: number
  resolveTime?: number
  resolveNote?: string
  resolveBy?: string
}

/** 模型编号 0 表示总预算。修订号防止并发覆盖，空金额取消限制。 */
export interface BudgetPolicy {
  modelId: string
  amount: number | null
  warningPercent: number
  hard: boolean
  revision: number
}

export interface BudgetRow extends BudgetPolicy {
  modelName: string
  inputPrice?: number
  outputPrice?: number
  spent: number
  reserved: number
  pendingCount: number
  uncovered: number
  warning: boolean
}

const root = '/ai/cost'
/** 分开请求不同权限范围。平台接口仅返回聚合值，禁止下钻其他租户的调用。 */
export const costApi = {
  bills: (scope: BillScope, params: CostFilter, signal: AbortSignal) =>
    request.get<{ records: CostCall[]; summary: CostSummary }>(root + '/' + scope, { params, signal }).then(r => r.data),
  board: (signal: AbortSignal) => request.get<BudgetRow[]>(root + '/board', { signal }).then(r => r.data),
  platform: (month: string, after: string, signal: AbortSignal) =>
    request.get<CostSummary[]>(root + '/platform', { params: { month, after }, signal }).then(r => r.data),
  budget: (policy: BudgetPolicy) => request.post<void>(root + '/budget', policy),
  resolve: (id: string, amount: string, note: string) => request.post<void>(root + '/' + id + '/resolve', { amount, note })
}
