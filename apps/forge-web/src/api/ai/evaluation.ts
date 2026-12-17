import { request } from '@/utils/request'
import type { AgentTask } from './agentTask'

/** 评分协议随评测集版本冻结。首版没有 strategy 字段，按 FACT 处理。 */
export type Strategy = 'FACT' | 'SUMMARY' | 'TITLE' | 'TEMPLATE' | 'SKILL'

/** 后端业务 Agent 提供的场景标识和公开合成样本，排序与可用性均以接口为准。 */
export interface ScenarioOption {
  code: string
  name: string
  datasetName: string
  strategy?: Strategy
  samples: Sample[]
}
export type Factor = 'MODEL' | 'SKILL' | 'CONFIG'
export type Side = 'BASE' | 'CANDIDATE'
export type Verdict = 'ACCEPT' | 'REJECT'

/** 单个样本的原文、独立的评分依据与期望建议。 */
export interface Sample {
  title: string
  input: string
  mockResult: string
  expected: string[]
  forbidden: string[]
  evidence: string
  action: string
  /** 仅保留获授权的来源编号，按字符串处理长整型。 */
  sourceRunId?: string
}

/** 每次保存生成不可变版本，比例为百分数，费用为元。 */
export interface Dataset {
  name: string
  scenario: string
  strategy?: Strategy
  limits: { minStructure: number; minBusiness: number; maxRejected: number; maxTokens: number; maxCost?: number | null }
  samples: Sample[]
}

export interface SetRow {
  id: string
  seriesKey: string
  revision: number
  name: string
  scenario: string
  scenarioName: string
  sampleCount: number
  fingerprint: string
  createdAt: number
}

/** 目录不返回凭据或技能正文。 */
export interface Options {
  agents: { id: string; name: string; scenario: string }[]
  models: { id: string; name: string }[]
  skills: { ref: string; name: string }[]
}

/** 已鉴权运行的业务归属及可追加的评测集，不带运行步骤或回答。 */
export interface ImportOptions {
  source: { target: Options['agents'][number]; hint: string }
  destinations: Pick<SetRow, 'id' | 'name' | 'revision' | 'sampleCount'>[]
}

/** 裁判参考意见，judgedAt 为毫秒时间戳。 */
export interface Judgment {
  score: number
  reason: string
  modelId: string
  modelName: string
  judgedAt: number
}

export type Choice =
  | { factor: 'MODEL'; baseModel: string; candidateModel: string }
  | { factor: 'CONFIG'; guidance: string }
  | { factor: 'SKILL'; baseSkill?: string; candidateSkill?: string }

export interface Ticket { batchId: string }

export interface Batch extends Omit<SetRow, 'seriesKey' | 'fingerprint'> {
  setId: string
  agentId: string
  factor: Factor
  taskId: string
  state: AgentTask['status'] | 'ARCHIVED'
  completed: number
  originId?: string
  pilotState: 'NONE' | 'ACTIVE' | 'REVERTED' | 'RELEASED' | 'SUPERSEDED'
}

/** 版本指纹由后端生成，重跑不提交前端草稿。 */
interface Arm {
  model: { id: string; name: string; fingerprint: string }
  skills: string[]
  fingerprint: string
}
export interface ResultRow {
  id: string
  sampleNo: number
  side: Side
  outcome: 'PASS' | 'FORMAT' | 'FACT' | 'EVIDENCE' | 'ACTION' | 'FAILED'
  output: string
  reason: string
  durationMs: number
  inputTokens?: number | null
  outputTokens?: number | null
  cost?: number | null
  verdict?: Verdict
  comment?: string
  reviewedAt?: number
  judgment?: Judgment
}

/** 通过率用 total，驳回率只用 reviewed，缺少用量的组不能呈现为免费。 */
export interface Metrics {
  total: number
  judged: number
  pendingReview: number
  reviewed: number
  rejected: number
  failed: number
  structured: number
  passed: number
  p95Ms?: number | null
  tokens: string
  usageCount: number
  cost?: number | null
}

/** 真实试点运行去重统计。模型步骤总耗时单位为毫秒，最近启动时间为毫秒时间戳。 */
export interface PilotStats {
  total: number
  succeeded: number
  failed: number
  invalid: number
  cancelled: number
  running: number
  waiting: number
  calls: number
  timed: number
  durationMs: string
  tokensIn: string
  tokensOut: string
  missingUsage: number
  lastStartTime?: number
}

/** 当前租户的试点决定。历史批次可能缺少快照，估算金额（元）为空表示无法核算。 */
export interface Rollout {
  stats?: PilotStats
  cost?: number | null
  releaseBlockers: string[]
  previousReleaseId?: string
  /** 正式发布时间，毫秒时间戳。 */
  releaseTime?: number
  releaseNote?: string
}

/** 每种操作独立调用授权端点，避免旧弹窗将试点回退误发为撤回正式版。 */
export type PilotAction = 'pilot' | 'rollback' | 'release' | 'withdraw'

/** 评测报告和可选的试点实效。试点、回退时间均为毫秒时间戳。 */
export interface Report {
  rollout?: Rollout
  batch: Batch
  dataset: Dataset
  plan: {
    agentName: string
    start: { choice: Choice }
    revision: string
    setHash: string
    base: Arm
    candidate: Arm
    fingerprint: string
  }
  items: ResultRow[]
  base: Metrics
  candidate: Metrics
  trend: { batchId: string; createdAt: number; baseHash: string; candidateHash: string; base: Metrics; candidate: Metrics }[]
  blockers: string[]
  publishNote?: string
  publishTime?: number
  rollbackNote?: string
  rollbackTime?: number
}

interface Page<T> { records: T[]; total: string }
const root = '/ai/evaluation'
const batches = root + '/batches'
export const evaluationApi = {
  /** 仅使用服务端解析的来源和同场景目录。 */
  source: (runId: string, signal: AbortSignal) =>
    request.get<ImportOptions>(root + '/sources/' + runId, { signal }).then(r => r.data),
  /** 生成一条临时候选，确认前不写入评测集。 */
  generate: (data: { agentId: string; scenario: string; sourceRunId?: string; focus: string; confirmed: boolean }, signal: AbortSignal) =>
    request.post<Sample>(root + '/samples/generate', data, { signal, timeout: 30000 }).then(r => r.data),
  /** 裁判只读取服务端已保存的单侧答卷，成功后独立保留参考分和理由。 */
  judge: (id: string, itemId: string, modelId: string, confirmed: boolean, signal: AbortSignal) =>
    request.post<Judgment>(`${batches}/${id}/items/${itemId}/judge`, { modelId, confirmed }, { signal, timeout: 30000 }).then(r => r.data),
  /** 新建时读取当前可用场景。无需用户具备模型试跑权限，空目录时不回退至本地示例。 */
  scenarios: (signal: AbortSignal) =>
    request.get<ScenarioOption[]>(root + '/scenarios', { signal }).then(r => r.data),
  /** 目录和报告分别授权，轮询可中止。 */
  sets: (pageNum: number, pageSize: number, signal: AbortSignal) =>
    request.get<Page<SetRow>>(root + '/sets', { params: { pageNum, pageSize }, signal }).then(r => r.data),
  dataset: (id: string, signal: AbortSignal) =>
    request.get<Dataset>(`${root}/sets/${id}`, { signal }).then(r => r.data),
  save: (data: Dataset, confirmed: boolean, previousId?: string) =>
    request.post<string>(root + '/sets', { data, confirmed, previousId }).then(r => r.data),
  options: (signal: AbortSignal) => request.get<Options>(root + '/options', { signal }).then(r => r.data),
  /** 只发送当前选中的对照项，不携带其他面板值。 */
  start: (setId: string, agentId: string, choice: Choice) =>
    request.post<Ticket>(batches, { setId, agentId, choice }).then(r => r.data),
  /** 服务端按发布状态过滤，清空时包含所有批次。 */
  batches: (pageNum: number, pageSize: number, signal: AbortSignal, pilotState?: string) =>
    request.get<Page<Batch>>(batches, { params: { pageNum, pageSize, pilotState }, signal }).then(r => r.data),
  report: (id: string, signal: AbortSignal) =>
    request.get<Report>(`${batches}/${id}`, { signal }).then(r => r.data),
  rerun: (id: string) => request.post<Ticket>(`${batches}/${id}/rerun`).then(r => r.data),
  /** 导出必须经独立的服务端授权和审计。 */
  export: (id: string, signal: AbortSignal) =>
    request.post<Report>(`${batches}/${id}/export`, undefined, { signal }).then(r => r.data),
  review: (id: string, item: string, verdict: Verdict, comment: string) =>
    request.post<void>(`${batches}/${id}/items/${item}/review`, { verdict, comment }),
  /** 试点、回退、正式发布和撤回使用报告指纹二次确认，只对当前租户生效。 */
  pilot: (id: string, action: PilotAction, agentId: string, fingerprint: string, note: string) =>
    request.post<void>(`${batches}/${id}/${action}`, { agentId, fingerprint, note })
}
