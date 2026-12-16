import request from '@/utils/request'
import type { ToolRisk } from './agentAccess'

/** 管理端使用的工具定义与关联 Agent。 */
export interface AgentToolItem {
  definition: {
    code: string
    title: string
    module: string
    scope: 'CONVERSATION' | 'BUSINESS'
    effect: 'READ' | 'WRITE'
    risk: ToolRisk
    requiresApproval: boolean
    description: string
    inputSchema: Record<string, unknown>
  }
  available: boolean
  agents: { code: string; name: string; enabled: boolean }[]
}

/** Agent 的工具范围和授权来源。 */
export interface AgentTools {
  agentCode: string
  agentName: string
  enabled: boolean
  source: 'CONVERSATION' | 'BUSINESS_DEFINITION' | 'BUSINESS_CONFIG'
  tools: AgentToolItem[]
  configuredCodes: string[]
}

export const agentToolsApi = {
  /** 获取包括已停用工具在内的目录。 */
  list: () => request.get<AgentToolItem[]>('/ai/agent/tools').then(res => res.data),
  /** 获取 Agent 在其入口的工具范围。 */
  get: (id: number) => request.get<AgentTools>(`/ai/agent/config/${id}/tools`).then(res => res.data)
}
