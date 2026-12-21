import request from '@/utils/request'
import type { AgentJob } from './agent'
import type { BotJob } from './bot'
import type { ScheduleId } from './schedule'

/** 单智能体和团队共用租户任务的生命周期。岗位编号独立于这两种任务。 */
export type AutomationKind = 'AGENT' | 'TEAM' | 'BOT'

/** 仅编辑定时任务时加载指令，列表查询不包含输入正文。 */
export type JobSettings = Pick<AgentJob, 'id' | 'jobName' | 'agentCode' | 'teamCode' | 'cronExpression' | 'status' | 'inputTemplate'>
/** 复用最近运行入口所需的最小字段。 */
export type JobSummary = Omit<JobSettings, 'inputTemplate'> & Pick<AgentJob, 'lastRunId' | 'lastRunReadable'>

/** updatedAt 为秒级时间戳。按 kind 区分原始对象，禁止只用 id 路由操作。 */
export type AutomationRow = { updatedAt: number } & (
  { kind: 'BOT'; bot: BotJob; job: null } | { kind: 'AGENT' | 'TEAM'; job: JobSummary; bot: null }
)

/** 省略类型或状态时匹配所有可见计划，页号从 1 开始。 */
export interface AutomationQuery {
  keyword?: string
  state?: BotJob['state']
  kind?: AutomationKind
  pageNum: number
  pageSize: number
}

/** total 为当前类型的分页总数，counts 按相同名称和启停状态统计。 */
export interface AutomationPage {
  list: AutomationRow[]
  counts: Partial<Record<AutomationKind, number | string>>
  total: number | string
}

/** 统一查询入口，不代理任何执行或写入操作。 */
export const automationApi = {
  /** 查询本租户可见计划，切换租户、页面或搜索条件时可中止旧请求。 */
  list: (params: AutomationQuery, signal: AbortSignal) =>
    request.get<AutomationPage>('/ai/automation/list', { params, signal }).then(res => res.data),
  /** 核验任务配置权限后再读取当前指令。 */
  settings: (id: ScheduleId, signal: AbortSignal) =>
    request.get<JobSettings>('/ai/automation/jobs/' + id, { signal }).then(res => res.data)
}
