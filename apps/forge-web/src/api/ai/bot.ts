import request from '@/utils/request'
import type { ExecutionSummary, ScheduleId } from './schedule'

/** 主键保留服务端的长整数字符串，避免丢失精度。 */
export type BotId = ScheduleId

/** 仅控制显示。配置、运行、审批和收件仍由后端按实际模板验证。 */
export interface BotCapabilities {
  serviceIdentity: boolean
  reportable: boolean
  permissionLabel?: string | null
  metricLabel?: string | null
}

/** 由已部署的业务 Agent 注册，时限为单次执行秒数上限。 */
export interface BotTemplate {
  code: string
  name: string
  description: string
  toolName: string
  timeoutSeconds: number
  capabilities: BotCapabilities
  /** 服务身份的每个工具都要匹配模板范围，不能只执行部分授权。 */
  supportedTools: string[]
}

/** 只保存用户确认的服务身份编号和版本。本地岗位没有绑定。 */
export interface BotAssignment {
  identityId: BotId
  identityRevision: number
}

/** 新建版本为 0，时间为上海时间 HH:mm。静默起止同时为空表示关闭。 */
export interface BotSettings extends Partial<BotAssignment> {
  botName: string
  templateCode: string
  firstTime: string
  intervalHours: number
  quietStart: string | null
  quietEnd: string | null
  dailyLimit: number
  revision: number
}

/** 仅限本人。今日占用包含预留和已使用。nextFireTime 为秒级时间戳。 */
export interface BotJob extends BotSettings {
  id: BotId
  templateName: string
  /** 模板已下线或失去可见资格时仅保留历史摘要。 */
  capabilities: BotCapabilities | null
  ownerName: string
  state: 'ACTIVE' | 'PAUSED'
  occupied: number
  nextFireTime: number | null
}

/** 尝试记录。窗口、创建、完成时间均为秒级时间戳，草稿只在打开时拉取。 */
export interface BotExecution extends ExecutionSummary, Partial<BotAssignment> {
  state: Exclude<ExecutionSummary['state'], 'WAITING_APPROVAL'>
  budgetState: 'USED' | 'RESERVED' | 'RELEASED'
  dailyLimit: number
  revision: number
}

interface Page<T> { list: T[]; total: number | string }
const base = '/ai/bot'
const events = (id: BotId) => base + '/' + id + '/executions'

/** 当前租户的个人巡检岗位。服务端从登录身份推导负责人。 */
export const botApi = {
  /** 列出随业务模块发布的只读模板。 */
  templates: () => request.get<BotTemplate[]>(base + '/templates').then(res => res.data),
  /** 按名称和调度状态分页。 */
  list: (params: { keyword: string; state: string; pageNum: number; pageSize: number }) =>
    request.get<Page<BotJob>>(base + '/list', { params }).then(res => res.data),
  /** 新建时不启用，修改时必须先暂停并提交原版本。 */
  save: (id: BotId | undefined, settings: BotSettings) =>
    (id == null ? request.post<BotId>(base, settings) : request.put<BotId>(base + '/' + id, settings)).then(res => res.data),
  /** 启停周期任务。暂停也会撤销本次未完成的周期巡检。 */
  toggle: (row: BotJob, enabled: boolean) =>
    request.put<void>(base + '/' + row.id + '/schedule', { revision: row.revision, enabled }),
  /** 手动加入队列，返回本分钟同一窗口的尝试编号。 */
  trial: (row: BotJob) =>
    request.post<BotId>(base + '/' + row.id + '/trial', { revision: row.revision }).then(res => res.data),
  /** 分页读取巡检记录及预算状态。 */
  history: (id: BotId, pageNum: number, pageSize: number) =>
    request.get<Page<BotExecution>>(events(id), { params: { pageNum, pageSize } }).then(res => res.data),
  /** 复核岗位业务权限或原服务身份授权后读取本人纯文本结果。 */
  draft: (id: BotId, execution: BotId) =>
    request.get<string>(events(id) + '/' + execution + '/draft').then(res => res.data),
  /** 用当前配置在原失败窗口下新增一次尝试。 */
  retry: (row: Pick<BotJob, 'id' | 'revision'>, execution: BotId) =>
    request.post<BotId>(events(row.id) + '/' + execution + '/retry', { revision: row.revision }).then(res => res.data),
  /** 取消排队或在途草稿，不撤销已发生的模型用量。 */
  cancel: (id: BotId, execution: BotId) => request.post<void>(events(id) + '/' + execution + '/cancel')
}
