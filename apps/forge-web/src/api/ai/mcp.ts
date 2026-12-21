import { request, type PageResult } from '@/utils/request'

/** 可选的回执服务。在线服务需要携带登记主键和版本，预置服务这两项为空。 */
export interface McpOption {
  code: string
  name: string
  callbackId: string
  credentialReady: boolean
  serviceId?: string | null
  serviceRevision?: number | null
}

/** 本地最小审计。历史接口可能缺少编号，时间为 Unix 秒，耗时为毫秒。 */
export interface McpCall {
  id?: string
  toolCode: string
  /** 仅 BOT 调用记录服务身份编号与本次确认的授权版本。 */
  botIdentityId?: string | null
  botRevision?: number | null
  /** 巡检尝试编号。手动验证没有此编号。 */
  botExecutionId?: string | null
  remoteTool?: string | null
  serviceCode: string | null
  resultCode: string
  elapsedMs: number | null
  timeoutDetail?: string | null
  createTime: number
}

/** 调用历史筛选。时间为本地起止时间（含边界），运行编号只用于收窄已有权限。 */
export interface McpCallQuery {
  pageNum: number
  pageSize: number
  serviceCode?: string
  tool?: string
  resultCode?: string
  startTime?: string
  endTime?: string
  runId?: string
}

/** 本地诊断。未知外发、核验或审批状态保持为空，禁止用当前配置推断。 */
export interface McpCallDetail {
  call: McpCall
  runId?: string | null
  /** 可见关联运行的当前 Agent 名称。 */
  agentName?: string | null
  /** 原工具绑定依然有效时，由当前租户授权目录提供展示名和仓库。 */
  toolTitle?: string | null
  repository?: string | null
  approvalMode?: string | null
  approved?: boolean | null
  authenticated?: boolean | null
  attempted?: boolean | null
  responded?: boolean | null
  steps: { title: string; elapsedMs: number }[]
  advice?: string | null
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

/** 服务端收窄后的平面字段。不会把远端说明、正则或脚本交给页面执行。 */
export interface McpField {
  type: 'string' | 'boolean' | 'integer' | 'number' | 'array'
  enum?: string[]
  minimum?: number
  maximum?: number
  minLength?: number
  maxLength?: number
  minItems?: number
  maxItems?: number
  items?: McpField
  default?: number
}

/** 远端工具经服务端核验后的本地说明。reason 非空表示仅展示，不可授权。 */
export interface McpTool {
  name: string
  title: string
  reason: string | null
  form?: {
    /** 历史表单中的 GitHub 标记，不能用于申请服务端权限。 */
    github: boolean
    repository: string | null
    agentCode: string | null
    schema: { properties: Record<string, McpField>; required: string[] }
  } | null
}

/** 已保存的服务只在登记人员视图返回地址。最近发现时间为秒级时间戳。 */
export interface McpService {
  id: string
  code: string
  name: string
  endpoint: string | null
  callbackId: string | null
  tools: McpTool[]
  grants: string[]
  /** 服务端按登记地址确定的适配器标识。旧接口无此字段。 */
  adapter?: string
  /** 服务已允许为公开仓库选择免审批。旧后端缺少本字段时隐藏开关。 */
  publicRead?: boolean
  /** 允许在公开仓库核验时复用当前服务令牌。旧后端缺少此字段时隐藏选项。 */
  authenticatedVerification?: boolean
  /** 由受信适配器指定的核验令牌接收域名，仅用于展示，不能随授权请求提交。 */
  verificationHost?: string | null
  checkedAt: number | null
  revision: number
  /** 空值表示自动选择服务默认时限，实际秒数由后端计算。 */
  timeoutSeconds?: number | null
  effectiveTimeoutSeconds?: number
}

/** 运维显式停用时仍可查看、撤权和体验演示。 */
export interface McpDirectory { onlineAllowed: boolean; services: McpService[] }

/** 令牌仅在保存时提交，编辑留空表示保留同一地址的凭据。 */
export interface McpSave {
  code: string
  name: string
  endpoint: string
  callbackId: string | null
  token?: string
  revision?: number
  timeoutSeconds?: number | null
}

/** 连接测试及调用结果只展示服务端处理后的纯文本。 */
export interface McpOutcome { success: boolean; message: string }

const services = '/ai/mcp/services'
// 仅真实 MCP 请求需覆盖最长 60 秒的整轮时限，并为本地校验、审计和网络往返留出余量。
const mcpRequestTimeoutMs = 70_000

/** 在线服务按登记编号和版本操作，真实请求不接受自由格式的工具参数。 */
export const mcpApi = {
  /** 按条件读取本租户审计，每次请求只查询本地数据。 */
  calls: (params: McpCallQuery, signal?: AbortSignal) =>
    request.get<PageResult<McpCall>>('/ai/mcp/calls', { params, signal, silent: true }).then(r => r.data),
  /** 按审计主键读取本次调用的阶段和建议，关联运行还需独立授权。 */
  call: (id: string, signal?: AbortSignal) =>
    request.get<McpCallDetail>(`/ai/mcp/calls/${id}`, { signal, silent: true }).then(r => r.data),
  /** 查询当前租户的接入和审计，不会请求接收方。 */
  setting: (signal?: AbortSignal) => request.get<McpProfile>('/ai/mcp/setting', { signal, silent: true }).then(r => r.data),
  /** 清空编码停用回执，在线服务同时核对选中时的版本。 */
  change: (serviceCode: string | null, revision: number, choice?: McpOption) => request.put('/ai/mcp/setting', {
    serviceCode, revision, serviceId: choice?.serviceId, serviceRevision: choice?.serviceRevision
  }),
  /** 列出当前租户的在线服务，不探测远端。 */
  directory: (signal: AbortSignal) => request.get<McpDirectory>(services, { signal, silent: true }).then(r => r.data),
  /** 创建或编辑。仅调整超时时保留原测试快照和授权。 */
  save: (id: string | undefined, body: McpSave) => id
    ? request.put(services + '/' + id, body) : request.post(services, body),
  /** 删除服务及其凭据，保留调用审计。 */
  remove: (row: McpService) => request.delete(services + '/' + row.id, { params: { revision: row.revision } }),
  /** 使用后端凭据完成握手并发现工具，不做真实业务查询。 */
  probe: (row: McpService, signal: AbortSignal) =>
    request.post<McpOutcome>(services + '/' + row.id + '/probe', null,
      { signal, timeout: mcpRequestTimeoutMs, params: { revision: row.revision } }).then(r => r.data),
  /** 完整替换只读授权。空数组撤销全部。认证核验仅提交授权人的选择，令牌和目标地址均由后端确定。 */
  grant: (row: McpService, tools: string[], repository?: string, publicRead?: boolean, authenticatedVerification?: boolean) =>
    request.put(services + '/' + row.id + '/grants', {
      revision: row.revision, tools, repository, publicRead, authenticatedVerification
    }),
  /** 手动试查已授权的工具。绑定仓库从服务授权读取，浏览器不传入仓库、令牌或地址。 */
  trial: (row: McpService, name: string, args: Record<string, unknown>, signal: AbortSignal) =>
    request.post<McpOutcome>(services + '/' + row.id + '/trial', { revision: row.revision, name, arguments: args },
      { signal, timeout: mcpRequestTimeoutMs }).then(r => r.data),
  /** 手动查询服务当前版本中授权的无参业务汇总。 */
  report: (row: McpService, name: string, signal: AbortSignal) =>
    request.post<McpOutcome>(services + '/' + row.id + '/reports/' + encodeURIComponent(name), null,
      { signal, timeout: mcpRequestTimeoutMs, params: { revision: row.revision } }).then(r => r.data),
  /** 只加载内置演示目录，禁止传入地址和凭据。 */
  demoTools: (signal: AbortSignal) => request.get<McpTool[]>(services + '/demo', { signal }).then(r => r.data),
  /** 仅使用模拟数据试查。 */
  demo: (name: string, signal: AbortSignal) =>
    request.post<McpOutcome>(services + '/demo/' + encodeURIComponent(name), null, { signal }).then(r => r.data),
  /** 只允许用户手动提交两个本地编号。浏览器不接触 Webhook 报文或指纹。 */
  receipt: (instanceId: string, recordId: string, signal: AbortSignal) =>
    request.post<McpReceipt>('/ai/mcp/workflow-receipt', { instanceId, recordId },
      { signal, silent: true, timeout: mcpRequestTimeoutMs }).then(r => r.data)
}
