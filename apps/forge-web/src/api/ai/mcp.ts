import { request } from '@/utils/request'

/** 运维已登记的只读服务。业务账号不能读取地址或凭据。 */
export interface McpOption {
  code: string
  name: string
  callbackId: string
  credentialReady: boolean
}

/** 最近调用只返回工具、服务、结果分类、耗时及提交时间。 */
export interface McpCall {
  toolCode: string
  serviceCode: string | null
  resultCode: string
  elapsedMs: number | null
  createTime: number
}

/** 部署开关、租户选择和 Agent 授权分别生效。 */
export interface McpProfile {
  enabled: boolean
  serviceCode: string | null
  revision: number
  active: boolean
  agentAllowed: boolean
  options: McpOption[]
  calls: McpCall[]
  perMinute: number
  timeoutSeconds: number
  maxBytes: number
}

/** 服务端已校验的本地文案，缺少回执时不推断接收方状态。 */
export interface McpReceipt { available: boolean; message: string }

export const mcpApi = {
  /** 查询当前租户的接入和审计，不会请求接收方。 */
  setting: (signal?: AbortSignal) => request.get<McpProfile>('/ai/mcp/setting', { signal, silent: true }).then(r => r.data),
  /** 仅保存服务编码和乐观锁版本。清空编码即停用。 */
  change: (serviceCode: string | null, revision: number) => request.put('/ai/mcp/setting', { serviceCode, revision }),
  /** 只允许用户手动提交两个本地编号。浏览器不接触 Webhook 报文或指纹。 */
  receipt: (instanceId: string, recordId: string, signal: AbortSignal) =>
    request.post<McpReceipt>('/ai/mcp/workflow-receipt', { instanceId, recordId }, { signal, silent: true }).then(r => r.data)
}
