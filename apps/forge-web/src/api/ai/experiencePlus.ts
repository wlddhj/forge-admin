import { request } from '@/utils/request'
import type { Experience, ExperienceId } from './experience'
import type { SkillId } from './skill'

/** 不转换长整型编号，所有时间戳均为秒。 */
type Id = ExperienceId
interface Page<T> { list: T[]; total: string | number }

/** 本人确认保存的白名单方法。 */
export interface PersonalMethod {
  id: Id
  runId: Id
  title: string
  description: string
  instructions: string
  fingerprint: string
  createTime: number
}

/** 本人撤回、租户授权和平台审阅分别留痕，未提出申请时状态为空。 */
export interface Sharing {
  candidate: Experience
  /** 初始采纳工作稿与本人同意的方法逐字匹配。 */
  matchesDraft: boolean
  requestId: Id | null
  state: 'REQUESTED' | 'WITHDRAWN' | 'DENIED' | 'AUTHORIZED' | 'PENDING' | 'REJECTED' | 'ADOPTED' | null
  requestedAt: number | null
}

/** 平台数据无租户、贡献者、来源或租户技能编号。 */
export interface ExperienceCopy {
  id: Id
  title: string
  description: string
  instructions: string
  fingerprint: string
  samples: number
  basePass: number
  candidatePass: number
  state: 'PENDING' | 'REJECTED' | 'ADOPTED'
  reviewable: boolean
  skillId: SkillId | null
  skillCode: string | null
  createTime: number
}

/** 同批次单侧自动判定汇总，无法估价时 cost 为 null。 */
interface Score {
  samples: number
  passed: number
  averageMs: number | string
  cost: number | null
}

/** 实际引用来自已发出的调用。受权限限制或没有结果时，不构造零值。 */
export interface MethodVersion {
  ref: string
  state: string
  original: boolean
  usage: { runs: string | number; calls: string | number; spent: number; unsettled: string | number } | null
  comparison: { batchId: Id; baseline: string | null; base: Score; candidate: Score } | null
}

export interface ExperienceTrace {
  skillId: SkillId
  code: string
  draftHash: string
  state: string
  unchanged: boolean
  costVisible: boolean
  evaluationVisible: boolean
  versions: MethodVersion[]
}

const base = '/ai/experience'
const params = (pageNum: number, pageSize: number) => ({ params: { pageNum, pageSize } })
const confirmation = (fingerprint: string) => ({ accepted: true, fingerprint })

/** 提炼与使用只传编号和确认指纹，不上传对话或方法原文。 */
export const methodApi = {
  /** 显式发起一次付费的可选辅助提炼，返回待确认的预览。 */
  assist: (runId: Id) => request.post<Experience>(base + '/run/' + runId + '/assist').then(r => r.data),
  /** 只保存给当前租户内的本人。 */
  save: (runId: Id, hash: string) =>
    request.post<PersonalMethod>(base + '/run/' + runId + '/personal', confirmation(hash)).then(r => r.data),
  /** 本人保存的方法。 */
  page: (page: number, size: number) =>
    request.get<Page<PersonalMethod>>(base + '/personal', params(page, size)).then(r => r.data),
  /** 插入对话前复查方法。 */
  get: (id: Id) => request.get<PersonalMethod>(base + '/personal/' + id).then(r => r.data),
  /** 删除仅影响个人列表。 */
  remove: (id: Id) => request.delete(base + '/personal/' + id),
  /** 本人在本租户提交过的候选和贡献进度。 */
  mine: (page: number, size: number) =>
    request.get<Page<Sharing>>(base + '/mine', params(page, size)).then(r => r.data),
  /** 只返回当前用户可独立审阅的相似候选。 */
  similar: (id: Id) => request.get<Experience[]>(base + '/' + id + '/similar').then(r => r.data),
  /** 合并采纳两条已核对的候选，返回同一工作稿编号。 */
  merge: (id: Id, fingerprint: string, peer: Experience, code: string) =>
    request.post<SkillId>(base + '/' + id + '/merge', {
      fingerprint, otherId: peer.id, otherFingerprint: peer.fingerprint, code
    }).then(r => r.data),
  /** 追溯采纳后的版本和效果，平台与租户使用不同的服务端入口。 */
  trace: (id: Id, platform = false) =>
    request.get<ExperienceTrace>(base + (platform ? '/copies/' : '/') + id + '/trace').then(r => r.data)
}

/** 贡献申请、授权和平台审阅相互独立，创建工作稿不发布技能。 */
export const contributionApi = {
  /** 本人确认后单独申请贡献。 */
  apply: (id: Id, hash: string) => request.post<Id>(base + '/' + id + '/contribute', confirmation(hash)),
  /** 仅待授权时可由本人撤回。 */
  withdraw: (id: Id) => request.post(base + '/contributions/' + id + '/withdraw'),
  /** 租户内待授权列表。 */
  queue: (page: number, size: number) =>
    request.get<Page<Sharing>>(base + '/contributions', params(page, size)).then(r => r.data),
  /** 通过时携带核对过的批次，拒绝无需评测。 */
  decide: (id: Id, fingerprint: string, approve: boolean, batchId?: Id) =>
    request.post(base + '/contributions/' + id + '/decide', { fingerprint, approve, batchId }),
  /** 仅平台独立审阅已授权副本。 */
  copies: (pageNum: number, pageSize: number, state?: string) =>
    request.get<Page<ExperienceCopy>>(base + '/copies', { params: { pageNum, pageSize, state } }).then(r => r.data),
  /** 确认核查后创建平台工作稿。 */
  adopt: (id: Id, fingerprint: string, code: string) =>
    request.post<SkillId>(base + '/copies/' + id + '/adopt', { fingerprint, code, checked: true }).then(r => r.data),
  /** 驳回后不允许重复采纳。 */
  reject: (id: Id, hash: string) => request.post(base + '/copies/' + id + '/reject', confirmation(hash))
}
