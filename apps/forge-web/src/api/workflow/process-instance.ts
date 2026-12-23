import { request } from '@/utils/request'
import type { PageResult } from '@/utils/request'
import type { AgentTask } from '@/api/ai/agentTask'
import type { ProcessInstance, ProcessInstanceQuery, ProcessStartRequest, ApprovalComment, ApprovalDetail, ApprovalEntry, AiDecisionRecords, BizViewData } from '@/types/workflow'

/** 流程诊断引用的只读投递记录。ID 保持字符串，保留后端长整数精度。 */
export interface InstanceDiagnosisDelivery {
  recordId: string
  callbackName?: string
  statusLabel: string
  httpStatus?: number
  retryCount?: number
  createTime?: string
}

/** 本次实际发生的一次核验或工具调用。source 表示由模型还是规则发起。 */
export interface InstanceDiagnosisStep {
  title: string
  summary: string
  source: 'AGENT' | 'RULE'
}

/** 系统诊断、执行方式及原始记录摘要。步骤和引用字段在旧版接口中可能省略。 */
export interface InstanceDiagnosis {
  title: string
  findings: string[]
  nextSteps: string[]
  deliveries: InstanceDiagnosisDelivery[]
  aiSuggestion?: string
  diagnosisMode?: 'AGENT' | 'RULE'
  steps?: InstanceDiagnosisStep[]
  citedRecordIds?: string[]
  /** 统一运行编号。保留字符串格式，便于关联 Agent 步骤。 */
  runId?: string
}

/** 批量任务的完整结果，按实例提交顺序保留各自的证据和结论。 */
export interface BatchDiagnosisReport {
  items: { instance: { id: string; title?: string }; diagnosis: InstanceDiagnosis }[]
}

/** 只读摘要调用的终态。只有通过业务验收才包含摘要，运行 ID 保留长整数精度。 */
export interface InstanceProgressSummary {
  runId: string
  status: 'SUCCEEDED' | 'FAILED' | 'INVALID_OUTPUT'
  value?: { stage: 'ACTIVE' | 'SUSPENDED' | 'ENDED'; text: string } | null
  failureReason?: string | null
}

export const processInstanceApi = {
  /** 按业务绑定实时查询本人任务。失败时由调用方提示，不能据此判定为只读。 */
  getApprovalEntry: (id: string, businessKey: string, signal?: AbortSignal) =>
    request.get<ApprovalEntry>(`/workflow/instance/${encodeURIComponent(id)}/approval-entry`, {
      params: { businessKey }, signal, silent: true
    }).then(res => res.data),
  page: (params: ProcessInstanceQuery) =>
    request.get<PageResult<ProcessInstance>>('/workflow/instance/list', { params }).then(res => res.data),
  myInstances: (params: ProcessInstanceQuery) =>
    request.get<PageResult<ProcessInstance>>('/workflow/instance/my', { params }).then(res => res.data),
  getById: (id: string) =>
    request.get<ProcessInstance>(`/workflow/instance/${id}`).then(res => res.data),
  start: (data: ProcessStartRequest) =>
    request.post('/workflow/instance/start', data).then(res => res.data),
  cancel: (id: string) =>
    request.delete(`/workflow/instance/${id}`).then(res => res.data),
  getDiagram: (id: string) =>
    request.getBlob(`/workflow/instance/${id}/diagram`, { responseType: 'blob' }),
  getComments: (id: string) =>
    request.get<ApprovalComment[]>(`/workflow/instance/${id}/comments`).then(res => res.data),
  getVariables: (id: string) =>
    request.get<Record<string, any>>(`/workflow/instance/${id}/variables`).then(res => res.data),
  getApprovalDetail: (id: string) =>
    request.get<ApprovalDetail>(`/workflow/instance/${id}/approval-detail`).then(res => res.data),
  getAiDecisions: (id: string) =>
    request.get<AiDecisionRecords>(`/workflow/instance/${id}/ai-decisions`).then(res => res.data),
  /** 只读排查指定实例的终态回调，把诊断错误交给详情对话框显示。 */
  diagnose: (id: string, signal?: AbortSignal) =>
    request.post<InstanceDiagnosis>(`/workflow/instance/${encodeURIComponent(id)}/diagnosis`, undefined, {
      silent: true,
      signal
    }).then(res => res.data),
  /** 对当前实例生成只读摘要，取消请求时由弹窗丢弃已失效的结果。 */
  summarizeProgress: (id: string, signal?: AbortSignal) =>
    request.post<InstanceProgressSummary>(`/workflow/instance/${encodeURIComponent(id)}/progress-summary`, undefined, {
      silent: true,
      signal
    }).then(res => res.data),
  /** 提交 1 至 10 个当前可见的实例，进度和结果由 Agent 后台任务接口读取。 */
  submitBatchDiagnosis: (instanceIds: string[]) =>
    request.post<AgentTask>('/workflow/instance/diagnosis/batch', { instanceIds }).then(res => res.data),
  urge: (id: string, data?: { comment?: string }) =>
    request.post(`/workflow/instance/${id}/urge`, data || {}),
  copy: (id: string, data: { copyUserIds: number[]; reason?: string }) =>
    request.post(`/workflow/instance/${id}/copy`, data),
  resume: (id: string) =>
    request.post(`/workflow/instance/${id}/resume`),
  /** 读取当前租户内实例绑定的业务摘要、只读详情和附件清单，需要实例查询权限。 */
  getBizView: (id: string) =>
    request.get<BizViewData>(`/workflow/instance/${id}/biz-view`).then(res => res.data),
  /** 按实例获取实时正文。预览抽屉传入取消信号时由抽屉展示加载错误。 */
  getBizPreview: (id: string, signal?: AbortSignal) =>
    request.getBlob(`/workflow/instance/${id}/biz-preview`, { signal, silent: !!signal }),
  /** 仅读取实例所属单据的附件。预览可传取消信号并自行提示错误，直接下载沿用全局提示。 */
  downloadBizAttachment: (id: string, attachmentId: string | number, signal?: AbortSignal) =>
    request.getBlob(`/workflow/instance/${id}/biz-attachment/${attachmentId}`, { signal, silent: !!signal })
}
