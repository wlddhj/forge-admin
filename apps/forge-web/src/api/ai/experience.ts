import { request } from '@/utils/request'
import type { SkillId } from './skill'

/** 编号沿用服务端长整型的原始表示，避免转换为浮点数。 */
export type ExperienceId = string | number

/** 状态由服务端推进，预览尚无状态。 */
export type ExperienceState = 'PENDING' | 'ADOPTED' | 'REJECTED' | 'WITHDRAWN'

/** 统计覆盖当前租户的所有候选。pending 包含本人提交，reviewable 仅含其他人提交的待审候选。 */
export interface ExperienceStatistics {
  total: number | string
  pending: number | string
  adopted: number | string
  rejected: number | string
  withdrawn: number | string
  reviewable: number | string
}

/** 仅含脱敏方法。未提交时编号和时间为空，时间戳单位为秒。draftHash 为首次转稿指纹。 */
export interface Experience {
  id: ExperienceId | null
  runId: ExperienceId
  mine: boolean
  title: string
  description: string
  instructions: string
  fingerprint: string
  state: ExperienceState | null
  reason: string | null
  skillId: SkillId | null
  skillCode: string | null
  draftHash: string | null
  createTime: number | null
  updateTime: number | null
}

const base = '/ai/experience'

/** 个人验收和租户审阅共用脱敏投影。任何入口都不提交原文、身份或租户编号。 */
export const experienceApi = {
  /** 预览本人已完成运行的方法，已提交时读取原候选状态。 */
  preview: (runId: ExperienceId) => request.get<Experience>(base + '/run/' + runId).then(r => r.data),
  /** 本人确认验收并同意分享预览后调用。 */
  submit: (runId: ExperienceId, fingerprint: string) =>
    request.post<Experience>(base + '/run/' + runId, { fingerprint, accepted: true }).then(r => r.data),
  /** 撤回自己的待审候选，终态不能再次提交。 */
  withdraw: (id: ExperienceId) => request.post(base + '/' + id + '/withdraw'),
  /** 入口和抽屉共享全租户统计，加载异常由页面就地提示，仍可独立访问列表。 */
  statistics: () => request.get<ExperienceStatistics>(base + '/statistics', { silent: true }).then(r => r.data),
  /** 按状态分页获取当前租户的经验候选，省略状态表示全部。 */
  page: (state: string | undefined, pageNum: number, pageSize: number) =>
    request.get<{ list: Experience[]; total: number | string }>(base + '/list', { params: { state, pageNum, pageSize } })
      .then(r => r.data),
  /** 只提交原指纹和字典原因码。 */
  reject: (id: ExperienceId, fingerprint: string, reason: string) =>
    request.post(base + '/' + id + '/reject', { fingerprint, reason }),
  /** 按已审阅的内容创建私有草稿，返回技能编号。 */
  adopt: (id: ExperienceId, fingerprint: string, code: string) =>
    request.post<SkillId>(base + '/' + id + '/adopt', { fingerprint, code }).then(r => r.data)
}
