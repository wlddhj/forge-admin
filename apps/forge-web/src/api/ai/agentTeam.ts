import request from '@/utils/request'
import type { AgentConfig } from './agent'

/** 继承可用目录、禁用所有工具，或仅允许指定工具。 */
export type TeamToolMode = 'INHERIT' | 'NONE' | 'SELECTED'

/** 按 Agent 编号保存的分工约定。每位接收方最多有四个必需来源，无来源时独立执行。 */
export interface TeamTaskRule {
  agentId: number
  deliverable: string
  inputAgentIds: number[]
}

/** Agent 团队成员 */
export interface TeamMember {
  agentId: number
  agentCode?: string
  agentName?: string
  memberRole: string
  toolMode?: TeamToolMode
  allowedTools?: string[]
  /** 后端发现历史策略有误时返回。修复前需要显式选择模式。 */
  toolPolicyError?: string
  maxSteps?: number | null
  sortOrder?: number
}

/** Agent 团队 */
export interface AgentTeam {
  id: number
  teamCode: string
  teamName: string
  description: string | null
  supervisorPrompt: string
  modelBindings: string | null
  maxRounds: number
  status: number
  remark: string | null
  createTime: string
  members: TeamMember[]
  /** 空数组或旧接口未返回时沿用普通调度。 */
  taskPlan?: TeamTaskRule[]
}

/** 团队保存请求（新增/编辑同构） */
export interface TeamSaveRequest {
  teamCode: string
  teamName: string
  description?: string
  supervisorPrompt: string
  modelBindings?: string
  maxRounds: number
  status?: number
  remark?: string
  members: TeamMember[]
  /** 关闭时显式传空数组，省略不能覆盖已开启的分工。 */
  taskPlan?: TeamTaskRule[]
}

export const agentTeamApi = {
  list: (status?: number) =>
    request.get<AgentTeam[]>('/ai/team/list', { params: status ? { status } : {} }),

  get: (id: number) => request.get<AgentTeam>(`/ai/team/${id}`),

  add: (data: TeamSaveRequest) => request.post('/ai/team', data),

  update: (id: number, data: TeamSaveRequest) => request.put(`/ai/team/${id}`, data),

  remove: (ids: number[]) => request.delete('/ai/team/' + ids.join(','))
}

export const getAgentTeams = (status?: number) => agentTeamApi.list(status).then(res => res.data)
export const getAgentTeam = (id: number) => agentTeamApi.get(id).then(res => res.data)

/** 团队可配置工具，编码与服务端目录一致。 */
export interface TeamToolOption {
  code: string
  title: string
  description: string
  highRisk: boolean
}

/** 从当前运行目录读取已经启用的团队工具。 */
export const getTeamTools = () =>
  request.get<TeamToolOption[]>('/ai/team/tools').then(response => response.data)

/** 成员可选项（从启用的 Agent 配置生成） */
export const memberAgentOptions = (configs: AgentConfig[]) =>
  configs.map(c => ({ value: c.id, label: `${c.agentName}（${c.agentCode}）` }))
