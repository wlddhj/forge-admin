import { request } from '@/utils/request'

/** 授权选择只回传服务端签发的工具编码和服务版本，不能指定仓库、服务地址或工具参数。 */
export interface BotBinding {
  code: string
  serviceRevision: number
}

/** 当前已核验的公开仓库工具。凭据核验方式由服务授权决定，身份编辑不能更改。 */
export interface BotToolOption {
  binding: BotBinding
  serviceCode: string
  serviceName: string
  toolName: string
  title: string
  repository: string
  authenticatedVerification: boolean
}

/** 新建时 revision 为零。每日限额按上海自然日计次，与岗位启动次数分开。 */
export interface BotIdentitySettings {
  name: string
  revision: number
  enabled: boolean
  dailyLimit: number
  bindings: BotBinding[]
}

/** 身份编号为十进制字符串，used 包含已经准入的失败与在途请求。失效绑定只提供数量。 */
export interface BotIdentity extends BotIdentitySettings {
  id: string
  used: number
  invalidCount: number
}

/** 租户共享的服务身份分页和当前可选工具。day 为上海预算日期。 */
export interface BotIdentityDirectory {
  list: BotIdentity[]
  total: string | number
  day: string
  online: boolean
  options: BotToolOption[]
}

const url = '/ai/bot/identities'

/** 一次人工确认使用一个请求编号。兼容未提供 randomUUID 的内网 HTTP 页面。 */
function requestId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

/** 管理本租户不可登录的服务身份。除显式验证外，所有接口只访问本地配置。 */
export const botIdentityApi = {
  /** 按页获取服务身份，包含当日用量和有效工具。 */
  list: (pageNum: number, pageSize: number) =>
    request.get<BotIdentityDirectory>(url, { params: { pageNum, pageSize } }).then(r => r.data),
  /** 新增或按版本更新。修改限额不会清零当天用量。 */
  save: (id: string | undefined, data: BotIdentitySettings) =>
    id ? request.put<void>(url + '/' + id, data) : request.post<void>(url, data),
  /** 紧急停用不依赖工具服务继续可用。 */
  disable: (row: BotIdentity) => request.put<void>(url + '/' + row.id + '/disable', { revision: row.revision }),
  /** 明确确认后只发一次验证，服务端固定查询一条，不返回仓库内容。超时后先核对审计。 */
  trial: (row: BotIdentity, binding: BotBinding) =>
    request.post<{ success: boolean; message: string }>(url + '/' + row.id + '/trial',
      { revision: row.revision, binding, requestId: requestId() }, { timeout: 70000 }).then(r => r.data)
}
