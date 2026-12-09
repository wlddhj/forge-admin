import { request } from '@/utils/request'

/** 用量日聚合行 */
export interface ApiUsageRow {
  id: number
  userId: number
  modelId: number
  /** 统计日零点的 Unix 时间戳，单位为秒。 */
  usageDate: number
  requestCount: number
  successCount: number
  failureCount: number
  totalInputTokens: number
  totalOutputTokens: number
  avgResponseTime: number
}

/** 用量汇总 */
export interface ApiUsageSummary {
  totalRequest: number
  successCount: number
  failureCount: number
  totalTokens: number
  avgResponseMs: number
}

export interface UsageQuery {
  pageNum: number
  pageSize: number
  userId?: number
  modelId?: number
  startDate?: string
  endDate?: string
}

export const usageApi = {
  /** 按筛选条件分页查询日用量，MyBatis Plus 的 records 为当前页明细。 */
  page: (params: UsageQuery) =>
    request.get<{ records: ApiUsageRow[]; total: number }>('/ai/usage/page', { params }).then(res => res.data),
  summary: (params: Omit<UsageQuery, 'pageNum' | 'pageSize'>) =>
    request.get<ApiUsageSummary>('/ai/usage/summary', { params }).then(res => res.data)
}
