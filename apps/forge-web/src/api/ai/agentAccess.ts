import request from '@/utils/request'

/** 工具风险由服务端定义，展示使用 ai_tool_risk 字典。 */
export type ToolRisk = 'READ' | 'RESTRICTED' | 'HIGH'

/** 已启用工具的审批方式。禁止调用由白名单未勾选表示，字典值 DENY 仅用于显示。 */
export type ToolApproval = 'NONE' | 'FIRST' | 'ALWAYS' | 'REQUIRED'

/** 租户可选择的工具上限和当前白名单。版本 0 表示尚未设置独立限制。 */
export interface AgentToolPolicy {
  revision: number
  /** 可用策略由平台下发，第一项为默认值。旧版响应未提供策略时只允许维护白名单。 */
  candidates: { code: string; title: string; risk: ToolRisk; requiresApproval: boolean; approvalOptions?: ToolApproval[] }[]
  codes: string[]
  /** 当前已选工具的生效策略，缺省表示后端还未升级。 */
  approvals?: Record<string, ToolApproval>
}

/** 只展示发起人名下解析完成的文档。长编号按原形式传回。 */
export interface KnowledgeDocument { id: number | string; fileName: string }

/** 单个 Agent 的个人知识库。失效文档只显示数量，保存时清除。 */
export interface AgentKnowledge {
  revision: number
  documents: KnowledgeDocument[]
  unavailable: number
  toolsEnabled: boolean
}

/** 运行步骤中的定位信息，位置从 1 开始，包含首尾。 */
export interface KnowledgeCitation {
  documentId: number | string
  field: 'fileName' | 'summary' | 'content'
  start: number
  end: number
}

/** 核对当前权限、原文和定位后返回的片段。 */
export interface CitationExcerpt {
  citation: string
  fileName: string
  matchedField: KnowledgeCitation['field']
  snippet: string
}

const url = (id: number | string) => '/ai/agent/config/' + id + '/access/'

export const agentAccessApi = {
  /** 获取当前租户对该 Agent 的白名单。 */
  tools: (id: number) => request.get<AgentToolPolicy>(url(id) + 'tools').then(res => res.data),
  /** 按版本整体替换白名单及所选工具的策略，空数组关闭全部工具。 */
  updateTools: (id: number, revision: number, codes: string[], approvals?: Record<string, ToolApproval>) =>
    request.put<void>(url(id) + 'tools', { revision, codes, approvals }),
  /** 获取本人知识库，不载入原文。 */
  knowledge: (id: number) => request.get<AgentKnowledge>(url(id) + 'knowledge').then(res => res.data),
  /** 根据文件名查询本人最近的 30 个匹配项。 */
  search: (id: number, keyword: string) =>
    request.get<KnowledgeDocument[]>(url(id) + 'documents', { params: { keyword } }).then(res => res.data),
  /** 更新当前用户的绑定，空数组撤销本人的所有文档授权。 */
  updateKnowledge: (id: number, revision: number, documentIds: (number | string)[]) =>
    request.put<void>(url(id) + 'knowledge', { revision, documentIds }),
  /** 按运行步骤和从零开始的序号定位片段，引用失效时接口拒绝读取。 */
  citation: (id: number | string, stepId: number | string, index: number) =>
    request.get<CitationExcerpt>(url(id) + 'citations/' + stepId + '/' + index).then(res => res.data)
}
