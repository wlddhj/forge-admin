import request from '@/utils/request'

/** 主键保留服务端的长整数字符串，避免丢失精度。 */
export type BotId = number | string

/** 由已部署的业务 Agent 注册，时限为单次执行秒数上限。 */
export interface BotTemplate {
  code: string
  name: string
  description: string
  toolName: string
  timeoutSeconds: number
}

/** 新建版本为 0，时间为上海时间 HH:mm。静默起止同时为空表示关闭。 */
export interface BotSettings {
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
  ownerName: string
  state: 'ACTIVE' | 'PAUSED'
  occupied: number
  nextFireTime: number | null
}

/** 尝试记录。窗口、创建、完成时间均为秒级时间戳，草稿只在打开时拉取。 */
export interface BotExecution {
  id: BotId
  windowTime: number
  createTime: number
  finishTime: number | null
  attemptNo: number
  /** 仅尚未产生下一次尝试的失败记录可重试，服务端跨页判断。 */
  retryable: boolean
  triggerType: 'SCHEDULE' | 'MANUAL' | 'RETRY'
  state: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'SKIPPED'
  budgetState: 'USED' | 'RESERVED' | 'RELEASED'
  dailyLimit: number
  runId: BotId | null
  message: string | null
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
  /** 核验当前工作流权限后读取纯文本草稿。 */
  draft: (id: BotId, execution: BotId) =>
    request.get<string>(events(id) + '/' + execution + '/draft').then(res => res.data),
  /** 用当前配置在原失败窗口下新增一次尝试。 */
  retry: (row: BotJob, execution: BotId) =>
    request.post<BotId>(events(row.id) + '/' + execution + '/retry', { revision: row.revision }).then(res => res.data),
  /** 取消排队或在途草稿，不撤销已发生的模型用量。 */
  cancel: (id: BotId, execution: BotId) => request.post<void>(events(id) + '/' + execution + '/cancel')
}
