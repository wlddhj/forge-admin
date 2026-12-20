import request from '@/utils/request'
import type { AgentCapability, AgentTrial } from './agentCapability'

/** 服务端维护的应用模板。工具和权限仅供核对，不能作为授权请求提交。 */
export interface AgentTemplate {
  code: string
  name: string
  description: string
  systemPrompt: string
  maxSteps: number
  sample: string
  skills: { ref: string; name: string }[]
  tools: { name: string; setup: string; permissions: string[] }[]
}

/** 创建前仅存于弹窗的草稿。modelId 为空跟随默认文本模型。 */
export interface CreationDraft {
  template: string
  agentName: string
  description: string
  systemPrompt: string
  modelId: string | number | null
  maxSteps: number
  skillBindings: string[]
}

/** 凭证只用于本次向导。expiresAt 为 Unix 秒，不能以本地状态替代发布前的后端校验。 */
export interface TestedAgent {
  result: AgentTrial
  receipt: string
  expiresAt: number
}

/** 保存完成后由服务端返回的新 Agent，不含模板样例或任何授权。 */
export interface CreatedAgent { id: string | number; agentCode: string; agentName: string }

const url = '/ai/agent/creation'

export const agentCreationApi = {
  /** 获取当前操作者可使用的模板，无模型或外部工具调用。 */
  templates: () => request.get<AgentTemplate[]>(url + '/templates').then(response => response.data),
  /** 解析当前草稿的实际模型、技能及限制，返回仅供本次试跑的预览指纹。 */
  preview: (draft: CreationDraft) => request.post<AgentCapability>(url + '/preview', draft).then(response => response.data),
  /** 仅在用户确认后试跑一次决策模型，样例不进入正式配置。 */
  trial: (draft: CreationDraft, fingerprint: string, input: string) =>
    request.post<TestedAgent>(url + '/trial', { draft, fingerprint, input }, { timeout: 20000 }).then(response => response.data),
  /** 服务端重新校验试跑凭证，成功后在所有租户启用配置。 */
  publish: (draft: CreationDraft, receipt: string) =>
    request.post<CreatedAgent>(url + '/publish', { draft, receipt }).then(response => response.data)
}
