import request, { request as apiRequest } from '@/utils/request'
import type { MethodSelection } from './assistant'
import type { KnowledgeCitation } from './agentAccess'
import type { CostSummary } from './cost'
import type { ExecutionSummary, ScheduleId } from './schedule'

/**
 * SSE、审批恢复和回看共用的事件。seq 在运行内唯一。团队 round 为调度轮次，assignment 为轮内分派序号，均从 1 开始。
 * 结构化分工的 dependsOn 是同轮依赖序号，sources 为交接坐标，deliverable 为交付要求，delivered 标识能否交付。
 * 专家池的 parallelism 是当前运行的并行上限。总结仅携带数量，逐条证据需打开本轮来源重新鉴权。
 */
export interface AgentEventFrame {
  event: 'STEP_START' | 'STEP_END' | 'THOUGHT' | 'REASONING' | 'TOOL_CALL' | 'TOOL_PROGRESS' | 'TOOL_RESULT' | 'APPROVAL_REQUIRED' | 'CONTENT' | 'FINAL' | 'ERROR'
  node: string | null
  name: string
  data: Record<string, unknown>
}

/** Agent 配置 */
export interface AgentConfig {
  id: number
  agentCode: string
  agentName: string
  graphKey: string
  description: string | null
  systemPrompt: string | null
  userPromptTemplate: string | null
  modelBindings: string | null
  /** 已绑定技能总数，只读。完整版本仅允许全局配置编辑者查看。 */
  skillCount?: number
  /** 执行入口类型。BUSINESS 由已授权的业务服务发起。 */
  executionMode?: 'LEGACY' | 'BUSINESS'
  /** 业务入口来源编码的非空 JSON 数组。 */
  allowedSources?: string | null
  /** 业务工具范围的 JSON 数组，空值或空数组关闭全部工具。 */
  allowedTools?: string | null
  /** 业务 Agent 单轮工具数上限。 */
  toolsPerStep?: number | null
  /** 业务 Agent 总执行预算，单位秒。 */
  timeoutSeconds?: number | null
  maxSteps: number
  status: number
  remark: string | null
  createTime: string
  updateTime: string
}

/** 内置或平台发布的固定版本。instructions 按纯文本展示，无正文权限时为空。 */
export interface AgentSkill {
  ref: string
  name: string
  description: string
  instructions: string
}

/** 单 Agent 当前有序引用、可用版本目录和允许绑定的最大数量。 */
export interface AgentSkills {
  bindings: string[]
  catalog: AgentSkill[]
  limit: number
}

/** 租户角色的技能目录，独立 Agent 的 inherited 为真时沿用平台设置。 */
export interface TenantAgentSkills extends AgentSkills {
  inherited: boolean
}

/** 本人对话最新的工具待办。编号保留十进制字符串，审批结论与工具、运行的结果分别显示。 */
export interface ChatApprovalState {
  runId: string
  todoId: string
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
}

/** 本次审批覆盖的完整调用范围。仅可办理时才有版本号，不能核对参数时只允许驳回。 */
export interface ChatApprovalReview {
  todo: ChatApprovalState
  version: string | null
  canApprove: boolean
  canReject: boolean
  firstApproval: boolean
  unavailable: boolean
  calls: Array<{ title: string; expert?: string | null; external: boolean; adapter?: string | null; parameters: Record<string, string> }>
}

/** 经用户二次确认的原待办。版本仅关联已查看的范围，不从浏览器提交工具名、参数或身份。 */
export interface ChatApprovalDecision {
  todoId: string
  version: string
  approved: boolean
  comment?: string
}

/** 对话中的安全提示码。读取失败和网络断开没有工具执行结论。 */
export type ChatIssue = 'ACCESS_DENIED' | 'REJECTED' | 'TIMEOUT' | 'TOOL_FAILED' | 'MODEL_ERROR'
  | 'RUN_FAILED' | 'CANCELLED' | 'UNCERTAIN' | 'DUPLICATE' | 'REFUSED'

/** 本次实际调用的本地标题和可核实的引用。仅点击某个位置后再校验并加载片段。 */
export interface ChatToolSource {
  stepId: string
  /** 恢复时的原交付保留实际工具步骤所属运行，避免误计为本轮调用。 */
  sourceRunId?: string
  seq: number
  agentId: string
  title: string
  mcp: boolean
  success: boolean
  citations: (KnowledgeCitation & { index: number })[]
}

/** 团队结论及其证据。ref 为轮次.分派序号，工具序号仅用于本次核验返回的列表。 */
export interface AgentTeamResult {
  findings: {
    text: string
    conflict: boolean
    contributions: { ref: string; name: string; upstream: boolean; toolSeqs: number[] }[]
  }[]
  /** 缺少有效交付及因输入预算省略的分派位置，均由后端判定。 */
  missing: string[]
  omitted: string[]
  /** unlinked 表示模型没有给出可核验的逐条关联。hidden 仅统计当前已无权查看的判断。 */
  unlinked: boolean
  hidden: number
}

/** 仅展示分派坐标和成员名。相同成员多次参与须按 ref 区分。 */
export interface RecoveryAssignment {
  ref: string
  name: string
}

/** 可选失败项、上游补齐后才启动的项和已交付项。没有失败项时仅重新总结。 */
export interface TeamRecovery {
  failed: RecoveryAssignment[]
  waiting: RecoveryAssignment[]
  reused: RecoveryAssignment[]
}

/** 个人账单按运行和成员分组，空编号表示主管、总结等公共调用。 */
export interface MemberBill extends Omit<CostSummary, 'tenantId'> {
  agentId: string | null
  name: string | null
}

/** 本人运行的授权来源。retryTarget 缺失时不能重试，modelSteps 仅统计有模型编号的归档步骤。 */
export interface AgentChatSources {
  runId: string
  issue?: ChatIssue | null
  retryTarget?: { team: boolean; code: string; name: string } | null
  retryOfRunId?: string | null
  retryRunId?: string | null
  skills: { roleId?: string | null; ref: string; name: string }[]
  tools: ChatToolSource[]
  teamResult?: AgentTeamResult | null
  recovery?: TeamRecovery | null
  /** 未授权时缺省。空数组表示尚无账单。 */
  teamBills?: MemberBill[] | null
  restricted: boolean
  diagnostics: boolean
  modelSteps: number
  tokensIn: number
  tokensOut: number
}

/** 用户核对目标、文本和影响后产生的请求。禁止携带旧图片、个人方法和调用参数。 */
export interface ConfirmedRetry {
  retryOfRunId: string
  /** 仅恢复选中位置，空数组仅重新总结，缺省为普通重试。 */
  recoverAssignments?: string[]
  confirmed: true
  agentCode?: string
  teamCode?: string
  content: string
}

/** Agent 运行记录 */
export interface AgentRun {
  id: number
  agentId: number | null
  teamId: number | null
  teamName?: string | null
  conversationId: number | null
  userId: number
  triggerType: 'CONVERSATION' | 'MANUAL' | 'SCHEDULED' | 'BUSINESS'
  /** 历史与轮询只含最近一张工具待办的结论，办理详情按需读取。 */
  chatApproval?: ChatApprovalState | null
  /** 对话历史按当时的模型、工具与审批结果汇总。 */
  chatIssue?: ChatIssue | null
  /** 仅主动重试时记录原运行编号。 */
  retryOfRunId?: string | number | null
  status: 'RUNNING' | 'WAITING_APPROVAL' | 'SUCCEEDED' | 'FAILED' | 'INVALID_OUTPUT' | 'CANCELLED'
  lastNode: string | null
  errorMsg: string | null
  /** 业务或对话运行的失败分类，旧运行可能省略。 */
  failureCode?: string | null
  /** 本轮技能指纹、业务阶段、提示词指纹和预算 JSON，旧运行可以为空。 */
  executionProfile?: string | null
  inputSummary: string | null
  finalAnswer: string | null
  startTime: string
  endTime: string | null
}

/** Agent 运行步骤 */
export interface AgentRunStep {
  /** 已授权团队运行的展示事件。旧记录可能没有分派位置，不能从 stepOutput 猜测。 */
  teamProgress?: AgentEventFrame | null
  id: number
  runId: number
  seq: number
  nodeName: string
  stepType: string
  modelId: number | null
  toolName: string | null
  stepInput: string | null
  stepOutput: string | null
  tokensIn: number
  tokensOut: number
  durationMs: number
  status: string
  errorMsg: string | null
  createTime: string
}

/** Agent 人工待办 */
export interface AgentTodo {
  id: number
  runId: number
  title: string
  content: string | null
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  handlerId: number | null
  /** 非空表示服务端按当前用户的业务候选人身份返回。 */
  approverIds?: string | null
  /** 汇报正文仅在待审批时按运行编号单独鉴权预览。 */
  botReport?: boolean
  runStatus?: string | null
  runError?: string | null
  handlerName: string | null
  handleComment: string | null
  handleTime: string | null
  createTime: string
}

/** Agent 定时任务 */
export interface AgentJob {
  id: ScheduleId
  jobName: string
  agentCode: string | null
  teamCode?: string | null
  sysJobId: ScheduleId | null
  inputTemplate: string | null
  cronExpression: string
  status: number
  lastRunId: ScheduleId | null
  /** 当前用户可以查看最近一次运行的详情和步骤，后端会在打开时再次校验。 */
  lastRunReadable?: boolean
  createTime: string
  updateTime: string
}

const attempts = (id: ScheduleId) => '/ai/agent/job/' + id + '/executions'

/** 通用 Agent 任务与执行记录。所有运行均不附加登录用户身份。 */
export const agentJobApi = {
  /** 按当前租户查询任务。 */
  page: (params: { jobName?: string; agentCode?: string; status?: number; pageNum: number; pageSize: number }) =>
    request.get<{ records: AgentJob[]; total: number }>('/ai/agent/job/list', { params }),

  /** 新建任务并关联系统调度。 */
  add: (data: Partial<AgentJob>) => request.post('/ai/agent/job', data),

  /** 更新空闲任务的调度和指令。 */
  update: (id: ScheduleId, data: Partial<AgentJob>) => request.put(`/ai/agent/job/${id}`, data),

  /** 停用时取消尚未启动的周期执行。 */
  changeStatus: (id: ScheduleId, status: number) =>
    request.put(`/ai/agent/job/${id}/status`, null, { params: { status } }),

  /** 删除任务及其调度，保留运行历史。 */
  remove: (id: ScheduleId) => request.delete(`/ai/agent/job/${id}`),

  /** 兼容旧客户端，同步等待执行结果。 */
  runOnce: (id: ScheduleId) => request.post<AgentRun>(`/ai/agent/job/${id}/run`),

  /** 手动提交并返回本窗口执行编号，结果通过记录查询。 */
  submit: (id: ScheduleId) => request.post<ScheduleId>(attempts(id)).then(res => res.data),

  /** 按提交倒序分页，不读取指令和模型输出。 */
  history: (id: ScheduleId, pageNum: number, pageSize: number) =>
    request.get<{ list: ExecutionSummary[]; total: number | string }>(attempts(id),
      { params: { pageNum, pageSize } }).then(res => res.data),

  /** 原窗口失败尝试按当前配置重试，重复提交复用同一后继。 */
  retry: (id: ScheduleId, execution: ScheduleId) =>
    request.post<ScheduleId>(attempts(id) + '/' + execution + '/retry').then(res => res.data),

  /** 取消排队或执行中的任务，移交审批后由待办处理。 */
  cancel: (id: ScheduleId, execution: ScheduleId) => request.post<void>(attempts(id) + '/' + execution + '/cancel')
}

export const agentApi = {
  listConfigs: (status?: number) =>
    request.get<AgentConfig[]>('/ai/agent/config/list', { params: status ? { status } : {} }),

  /** 预览后保存携带原配置摘要，兼容直接启停。 */
  updateConfig: (id: number, data: Partial<AgentConfig>, expectedRevision?: string) =>
    request.put(`/ai/agent/config/${id}`, data, { params: { expectedRevision } }),

  /** 读取当前 Agent 的技能绑定与可用目录，要求全局配置编辑权限。 */
  getSkills: (id: string | number) =>
    request.get<AgentSkills>(`/ai/agent/config/${id}/skills`),

  /** 以打开时的 expected 校验并发变更，按传入顺序替换技能，bindings 为空数组时全部解绑。 */
  updateSkills: (id: string | number, expected: string[], bindings: string[]) =>
    request.put(`/ai/agent/config/${id}/skills`, { expected, bindings }),

  /** 读取当前租户的指定角色。teamId 为零表示独立 Agent，团队的 agentId 为零表示主管。 */
  getTenantSkills: (teamId: string | number, agentId: string | number) =>
    request.get<TenantAgentSkills>('/ai/tenant-skill/bindings/' + teamId + '/' + agentId),

  /** 同时校验原绑定与继承状态。显式空数组停用该角色的所有技能。 */
  updateTenantSkills: (teamId: string | number, agentId: string | number,
    data: { expected: string[]; expectedInherited: boolean; bindings: string[]; inherit: boolean }) =>
    request.put('/ai/tenant-skill/bindings/' + teamId + '/' + agentId, data),

  pageRuns: (params: { agentId?: number; status?: string; triggerType?: string; conversationId?: number; pageNum: number; pageSize: number }) =>
    request.get<{ records: AgentRun[]; total: number }>('/ai/agent/run/list', { params }),

  listConversations: () =>
    request.get<AgentConversation[]>('/ai/agent/conversations'),

  removeConversation: (id: number) =>
    request.delete(`/ai/agent/conversation/${id}`),

  getSteps: (runId: number | string) =>
    request.get<AgentRunStep[]>(`/ai/agent/run/${runId}/steps`),

  getRun: (id: number | string, silent = false) =>
    apiRequest.get<AgentRun>(`/ai/agent/run/${id}`, { silent }),

  /** 仅在通知面板展开且本人没有待办菜单时查询，无全局轮询。 */
  assignedPending: (signal: AbortSignal) =>
    apiRequest.get<boolean>('/ai/agent/todo/assigned-pending', { signal, silent: true, timeout: 4000 })
      .then(res => res.data === true),

  /** 可按待办编号定位，原候选人和通用审批权限仍由服务端检查。 */
  pageTodos: (params: { status?: string; pageNum: number; pageSize: number; assignedOnly?: boolean; todoId?: string }) =>
    request.get<{ records: AgentTodo[]; total: number }>('/ai/agent/todo/list', { params }),

  approveTodo: (id: number, comment?: string) =>
    request.post<AgentRun>(`/ai/agent/todo/${id}/approve`, { comment }),

  rejectTodo: (id: number, comment?: string) =>
    request.post<AgentRun>(`/ai/agent/todo/${id}/reject`, { comment }),

  cleanData: () =>
    request.post<CleanupResult>('/ai/agent/data-lifecycle/clean').then(res => res.data)
}

/** 运行数据清理结果统计 */
export interface CleanupResult {
  runDeleted: number
  stepDeleted: number
  todoDeleted: number
  checkpointDeleted: number
  /** 已清理的过期后台任务数。 */
  taskDeleted: number
  /** 超过任务保留期的时间线事件。 */
  taskEventDeleted: number
  conversationDeleted: number
  messageDeleted: number
  durationMs: number
}

export const getAgentConfigs = (status?: number) => agentApi.listConfigs(status).then(res => res.data)
/** Agent 会话列表项 */
export interface AgentConversation {
  conversationId: number
  title: string | null
  runCount: number
  lastRunId: number
  lastTime: string | null
}

export const getAgentRuns = (params: { agentId?: number; status?: string; triggerType?: string; conversationId?: number; pageNum: number; pageSize: number }) =>
  agentApi.pageRuns(params).then(res => res.data)
export const getAgentConversations = () => agentApi.listConversations().then(res => res.data)
/** 读取运行步骤，长整数 ID 可使用字符串传入。 */
export const getAgentSteps = (runId: number | string) => agentApi.getSteps(runId).then(res => res.data)
/** 按原编号只读加载本人对话的展示事件。避免为卡片下载运行审计中的原始输入输出。 */
export const getAgentChatProgress = (runId: number | string) =>
  apiRequest.get<AgentEventFrame[]>(`/ai/agent/run/${runId}/progress`, { silent: true }).then(res => res.data)
/** 只读展开一次对话的真实来源，受限或已变更的资源不返回正文和定位。 */
export const getAgentChatSources = (runId: string | number) =>
  apiRequest.get<AgentChatSources>(`/ai/agent/run/${runId}/sources`, { silent: true }).then(res => res.data)
/** 加载本人本次暂停的审批范围。无办理资格时仅可见状态。 */
export const getChatApproval = (runId: string | number) =>
  apiRequest.get<ChatApprovalReview>(`/ai/agent/run/${runId}/approval`, { silent: true }).then(res => res.data)
/** 原运行仅提交一次审批决定。提交结果未知时只读刷新，禁止自动重发。 */
export const decideChatApproval = (runId: string | number, decision: ChatApprovalDecision) =>
  apiRequest.post<ChatApprovalState>(`/ai/agent/run/${runId}/approval`, decision, { silent: true }).then(res => res.data)
/** 读取运行详情，路由中的 ID 保持字符串。对话自动补读时静默，避免断网重复弹窗。 */
export const getAgentRun = (id: number | string, silent = false) => agentApi.getRun(id, silent).then(res => res.data)
export const getAgentTodos = (params: Parameters<typeof agentApi.pageTodos>[0]) =>
  agentApi.pageTodos(params).then(res => res.data)

/** 交互对话选择单 Agent 或团队，本轮方法与正文分开传递。身份切换可通过 signal 取消旧流。 */
export const streamAgentChat = (
  body: {
    agentCode?: string
    teamCode?: string
    conversationId?: number
    content: string
    images?: string[]
    personalMethod?: MethodSelection
    retryOfRunId?: never
  } | (ConfirmedRetry & { conversationId: number }),
  onEvent: (frame: AgentEventFrame) => void,
  onError?: (message: string) => void,
  signal?: AbortSignal
) => {
  const token = localStorage.getItem('token') || ''
  // 重试走单独的确认入口。网络失败时不重发，也不能降级成普通提问。
  const endpoint = body.retryOfRunId != null ? 'retry' : 'stream'
  return fetch('/admin-api/ai/agent/chat/' + endpoint, {
    signal,
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${token}`,
      'X-Tenant-Id': localStorage.getItem('tenantId') || '1'
    },
    body: JSON.stringify(body)
  }).then(async (response) => {
    // 权限或参数错误可能经统一拦截器返回 HTTP 200 的 JSON。只映射错误码，绝不渲染后台异常正文。
    if (response.headers?.get('content-type')?.includes('application/json') || [401, 403, 404, 409].includes(response.status)) {
      const result = await response.json().catch(() => null)
      const code = Number(result?.code ?? response.status)
      if ([400, 401, 403, 404, 409].includes(code)) {
        onEvent({ event: 'ERROR', node: null, name: 'run', data: {
          failureCode: code === 409 ? 'DUPLICATE' : code === 400 ? 'REFUSED' : 'ACCESS_DENIED'
        } })
      } else {
        // 网关或服务异常时不能断言服务端未收到请求。
        onError?.('暂时无法确认执行结果')
      }
      return
    }
    if (!response.ok || !response.body) {
      onError?.(`请求失败: ${response.status}`)
      return
    }
    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    for (;;) {
      const { done, value } = await reader.read()
      // 个别网关关闭连接前没有再写换行，仍需处理最后一个完整的终态帧。
      buffer += done ? decoder.decode() + '\n' : decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop() || ''
      for (const line of lines) {
        const trimmed = line.trim()
        if (!trimmed.startsWith('data:')) continue
        const payload = trimmed.slice(5).trim()
        if (!payload) continue
        try {
          onEvent(JSON.parse(payload))
        } catch {
          // 忽略无法解析的帧
        }
      }
      if (done) break
    }
  }).catch((e) => onError?.(String(e)))
}
