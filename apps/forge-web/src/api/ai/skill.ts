import request from '@/utils/request'

/** 服务端以字符串返回 Long 主键。兼容管理端传入数字，避免在请求前丢失精度。 */
export type SkillId = string | number

/** 平台技能目录行。revision 保护编辑并发，latestVersion 仅在发布时递增。 */
export interface SkillRow {
  id: SkillId
  code: string
  name: string
  description: string
  state: string
  revision: number
  latestVersion: number
  /** 最近一次更新的秒级时间戳。 */
  updateTime: number
}

/** 保存工作稿的全部可编辑字段，新建时修订号为零。 */
export interface SkillDraft {
  code: string
  name: string
  description: string
  instructions: string
  revision: number
}

/** 技能创建助手的只读结果。运行编号可供排查，只有通过验收的建议才包含可编辑字段。 */
export interface SkillGeneration {
  runId: SkillId
  status: 'SUCCEEDED' | 'FAILED' | 'INVALID_OUTPUT'
  value?: Omit<SkillDraft, 'revision'> | null
  failureReason?: string | null
}

/** 发布内容只读，使用 ref 精确标识历史版本。 */
export interface SkillVersion {
  ref: string
  name: string
  description: string
  instructions: string
  state: string
  fingerprint: string
  /** 发布的秒级时间戳。 */
  createTime: number
}

/** 一次固定虚构样例试跑。不提供用量时不按零计算。 */
export interface TrialSample {
  label: string
  input: string
  output: string
  valid: boolean
  inputTokens?: number | null
  outputTokens?: number | null
  durationMs: number
}

/** 当前修订对应的对照结果，基准引用为空表示无技能对照。 */
export interface SkillTrial {
  fingerprint: string
  model: string
  baselineRef?: string
  baseline: TrialSample[]
  candidate: TrialSample[]
  tools: string[]
}

/** 仅技能中心查询权限可见正文和审核意见。 */
export interface SkillDetail {
  skill: SkillRow
  instructions: string
  fingerprint: string
  authorId: SkillId
  submitterId?: SkillId
  reviewerId?: SkillId
  canReview: boolean
  trial?: SkillTrial | null
  versions: SkillVersion[]
  history: {
    action: string
    revision: number
    ref?: string
    fingerprint: string
    comment?: string
    operatorId: SkillId
    /** 操作发生的秒级时间戳。 */
    createTime: number
  }[]
}

/** 指定版本在所有租户的影响清单，hash 用于校验操作时范围是否发生变化。 */
export interface SkillImpact {
  agents: { id: SkillId; code: string; name: string }[]
  runs: { runId: SkillId; status: string }[]
  hash: string
  /** 平台只返回总数，私有技能还返回当前租户的绑定目标。 */
  tenantBindingCount: number
  targets: { teamId: SkillId; agentId: SkillId }[]
}

/** 平台分发页仅展示已授权租户的编号和名称。 */
export interface SkillGrantee {
  tenantId: SkillId
  name: string
}

const versionUrl = (base: string, id: SkillId, ref: string) => base + '/' + id + '/versions/' + encodeURIComponent(ref)

/** 两套页面复用交互协议。路径由入口固定，不接受用户提交的租户编号。 */
const centerApi = (base: '/ai/skill' | '/ai/tenant-skill') => ({
  /** 按编码、名称和工作稿状态分页查询。 */
  page: (params: { keyword?: string; state?: string; pageNum: number; pageSize: number }) =>
    request.get<{ list: SkillRow[]; total: number }>(base + '/list', { params }).then(res => res.data),
  /** 读取工作稿、版本、试跑与审核轨迹。 */
  detail: (id: SkillId) => request.get<SkillDetail>(`${base}/${id}`).then(res => res.data),
  /** 根据最多 1000 字符的脱敏需求生成建议，未确认前不写入技能目录。 */
  generate: (goal: string) =>
    request.post<SkillGeneration>(base + '/generate', { goal }, { timeout: 45000 }).then(res => res.data),
  /** 新建工作稿并返回技能编号。 */
  create: (data: SkillDraft) => request.post<SkillId>(base, data).then(res => res.data),
  /** 保存新修订，原试跑和审核资格随之失效。 */
  edit: (id: SkillId, data: SkillDraft) => request.put(`${base}/${id}`, data),
  /** 使用默认文本模型进行四次独立调用，最长等待 60 秒。 */
  trial: (id: SkillId, revision: number) =>
    request.post<SkillTrial>(`${base}/${id}/trial`, { revision }, { timeout: 60000 }),
  /** 锁定当前工作稿送审。 */
  submit: (id: SkillId, revision: number) => request.post(`${base}/${id}/submit`, { revision }),
  /** 提交指纹对应的人工审核意见。 */
  review: (id: SkillId, data: { revision: number; fingerprint: string; approve: boolean; comment: string }) =>
    request.post(`${base}/${id}/review`, data),
  /** 发布不可变版本，返回固定引用，不改动 Agent 绑定。 */
  publish: (id: SkillId, revision: number) => request.post<string>(`${base}/${id}/publish`, { revision }),
  /** 查询当前绑定和处于运行或等待审批状态的记录。 */
  impact: (id: SkillId, ref: string) => request.get<SkillImpact>(`${versionUrl(base, id, ref)}/impact`).then(res => res.data),
  /** 按预览范围停用版本，withdraw 为真时同时终止在途工作。 */
  retire: (id: SkillId, ref: string, withdraw: boolean, reason: string, impactHash: string) =>
    request.post(`${versionUrl(base, id, ref)}/${withdraw ? 'withdraw' : 'disable'}`, { reason, impactHash })
})

/** 平台技能中心接口。 */
export const skillApi = centerApi('/ai/skill')

/** 当前租户独立存储的私有技能中心接口。 */
export const tenantSkillApi = centerApi('/ai/tenant-skill')

/** 仅平台分发人可操作指定租户的版本授权。 */
export const skillGrantApi = {
  /** 读取该固定发布版本的授权列表。 */
  list: (id: SkillId, ref: string) =>
    request.get<SkillGrantee[]>(versionUrl('/ai/skill', id, ref) + '/grants').then(res => res.data),
  /** 授予或撤销，已保存的绑定不会随之改写。 */
  change: (id: SkillId, ref: string, tenantId: SkillId, granted: boolean) =>
    request.put(versionUrl('/ai/skill', id, ref) + '/grants', { tenantId, granted })
}
