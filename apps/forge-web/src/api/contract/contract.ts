import request, { request as typedRequest } from '@/utils/request'
import type { PageResult } from '@/utils/request'
import type { ContractItem, PaperSizeCode } from '@/types/contract'
import type { AgentTask } from '@/api/ai/agentTask'

/** 一项经过原文核验的评审发现。缺失类发现可只有核查说明。 */
export interface ContractReviewFinding {
  level: 'HIGH' | 'MEDIUM' | 'LOW'
  topic: string
  issue: string
  suggestion: string
  evidence: ContractReviewEvidence[]
}

/** 对应正文中从 1 开始的文本块和可逐字定位的引用。 */
export interface ContractReviewEvidence {
  paragraph: number
  quote: string
}

/** 本人评审报告，正文变更后仅返回报告中的历史摘录。 */
export interface ContractReviewReportView {
  report: {
    contractId: string
    templateVersionNo: number
    revision: string
    rulesVersion: string
    reviewProfile: string
    findings: ContractReviewFinding[]
  }
  stale: boolean
  paragraphs: { number: number; text: string }[]
}

/**
 * 合同 API
 */
export const contractApi = {
  page: (params: {
    pageNum: number
    pageSize: number
    title?: string
    contractNo?: string
    categoryId?: string
    status?: number
  }) => request.get<PageResult<ContractItem>>('/contract/contract/list', { params }).then(res => res.data),

  /** 获取合同详情及其绑定模板版本的变量定义。 */
  detail: (id: string) =>
    request.get<ContractItem>(`/contract/contract/${id}`).then(res => res.data),

  create: (data: { templateId: string; title: string; contractNo?: string; remark?: string; fieldValues?: Record<string, unknown> }) =>
    request.post<string>('/contract/contract', data).then(res => res.data),

  update: (data: { id: string; title: string; contractNo?: string; remark?: string; fieldValues?: Record<string, unknown> }) =>
    request.put('/contract/contract', data),

  /** 生成草稿标题建议。可补充不超过 60 字的业务主题，有实质变更时创建待办。 */
  proposeTitle: (id: string, topic?: string) =>
    request.post<{ runId: string; status: 'SUCCEEDED' | 'WAITING_APPROVAL' | 'INVALID_OUTPUT' | 'FAILED' }>(
      `/contract/contract/${id}/title-proposal`, topic ? { topic } : undefined, { timeout: 45000 }
    ).then(res => res.data),

  /** 发起已保存合同草稿的后台评审，返回任务进度。 */
  submitReview: (id: string) =>
    request.post<AgentTask>(`/contract/contract/${id}/review-tasks`).then(res => res.data),

  /** 查看本人完成的合同评审及仍可定位的正文。取消只停止该次读取。 */
  reviewReport: (id: string, taskId: string, signal?: AbortSignal) =>
    request.get<ContractReviewReportView>(`/contract/contract/${id}/review-tasks/${taskId}/report`, { signal })
      .then(res => res.data),

  /** 获取本人已完成的合同评审报告 PDF。 */
  downloadReviewReport: (id: string, taskId: string, signal?: AbortSignal) =>
    typedRequest.getBlob(`/contract/contract/${id}/review-tasks/${taskId}/report/pdf`, { signal }),

  /** 修改备注（任意状态可改，含审批中/已定稿） */
  updateRemark: (id: string, remark: string) =>
    request.put(`/contract/contract/${id}/remark`, { remark }),

  remove: (id: string) => request.delete(`/contract/contract/${id}`),

  /** 临时预览（编辑表单：版本+当前表单值，不落库） */
  previewDraft: (data: { templateVersionId: string; fieldValues?: Record<string, unknown> }) =>
    request.post<Blob>('/contract/contract/preview-draft', data, { responseType: 'blob' }) as unknown as Promise<Blob>,

  /** 实时预览 PDF（草稿态） */
  previewPdf: (id: string) =>
    request.post<Blob>(`/contract/contract/${id}/preview`, undefined, { responseType: 'blob' }) as unknown as Promise<Blob>,

  /** 打印 PDF（按所选纸张重渲染；拦截器对 blob 直接回数据） */
  printPdf: (id: string, data: { paperSize?: PaperSizeCode; customWidthMm?: number; customHeightMm?: number }) =>
    request.post<Blob>(`/contract/contract/${id}/print`, data, { responseType: 'blob' }) as unknown as Promise<Blob>,

  submit: (id: string) => request.post(`/contract/contract/${id}/submit`),

  /** 导出合同清单（blob 下载） */
  export: (params: { title?: string; contractNo?: string; categoryId?: string; status?: number }) =>
    request.post<Blob>('/contract/contract/export', null, {
      params,
      responseType: 'blob'
    }) as unknown as Promise<Blob>
}
