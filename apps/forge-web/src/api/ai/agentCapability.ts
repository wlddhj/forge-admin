import request from '@/utils/request'
import type { AgentConfig } from './agent'
import type { ToolApproval, ToolRisk } from './agentAccess'

/** 全局编辑允许的草稿字段。租户、来源、技能和工具授权只由服务端解析。 */
export type AgentDraft = Partial<Pick<AgentConfig, 'agentName' | 'description' | 'systemPrompt' | 'userPromptTemplate'
  | 'modelBindings' | 'maxSteps' | 'toolsPerStep' | 'timeoutSeconds' | 'remark'>>

/** 单次独立运行的预算。时限为秒，空值表示没有该项单独约束。 */
export interface CapabilityBudget {
  maxSteps: number | null
  toolsPerStep: number | null
  timeoutSeconds: number | null
}

/** 指定租户及调用入口下的服务端预览。revision 保护保存，fingerprint 保护试跑。 */
export interface AgentCapability {
  revision: string
  fingerprint: string
  agentName: string
  enabled: boolean
  business: boolean
  approvalRequired: boolean
  globalOnly: boolean
  scheduled: boolean
  sources: string[]
  resourceType: string | null
  models: {
    node: 'decision' | 'summary' | 'multimodal'
    binding: 'ID' | 'DEFAULT' | 'DECISION' | 'UNAVAILABLE'
    modelId: number | string | null
    modelName: string | null
    modelType: string | null
    maxTokens: number | null
    fastResponse: boolean
  }[]
  budget: CapabilityBudget
  /** 新建向导试跑的有效上限，单位为秒和 token。普通能力试跑仍按阶段预算执行。 */
  trialLimits?: { timeoutSeconds: number; maxTokens: number; lowReasoning: boolean } | null
  ceiling: CapabilityBudget
  /** 名称由各业务 Agent 提供。旧版服务缺少 name 时显示编码，试跑始终按 code 选择阶段。 */
  phases: { code: string; name?: string; timeoutSeconds: number; maxTokens: number | null; protocol: string }[]
  /** 对话工具包含当前审批方式，业务工具保留业务入口声明。 */
  tools: { code: string; title: string; requiresApproval: boolean; risk: ToolRisk; approvalMode?: ToolApproval | null }[]
  /** 当前入口可用文档数，试跑不会读取文档。 */
  documentCount: number
  inherited: boolean
  skillsVisible: boolean
  skillCount: number
  skills: { ref: string; sha256: string }[]
  changes: { field: string; before: string; after: string }[]
  issues: string[]
}

/** 无工具的单次模型回答，仅供本轮展示。调用时限为秒，耗时为毫秒。 */
export interface AgentTrial {
  fingerprint: string
  output: string
  truncated: boolean
  durationMs: number
  inputTokens: number | null
  outputTokens: number | null
  timeoutSeconds: number
  maxTokens: number
}

const url = (id: number) => '/ai/agent/config/' + id + '/capabilities'

export const agentCapabilityApi = {
  /** 未传草稿时查看当前能力，传入时对照数据库配置预览差异。切换定时入口不会创建任务。 */
  preview: async (id: number, scheduled: boolean, draft?: AgentDraft) => {
    const config = { params: { scheduled } }
    const response = draft
      ? await request.post<AgentCapability>(url(id) + '/preview', draft, config)
      : await request.get<AgentCapability>(url(id), config)
    return response.data
  },

  /** 仅在用户明确确认后调用一次决策模型，拒绝重用已变化的预览。 */
  trial: (id: number, scheduled: boolean,
    data: { draft?: AgentDraft; fingerprint: string; input: string; phase?: string }) =>
    request.post<AgentTrial>(url(id) + '/trial', data, { params: { scheduled }, timeout: 20000 }).then(res => res.data)
}
