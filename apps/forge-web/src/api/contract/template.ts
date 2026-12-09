import request from '@/utils/request'
import type { PageResult } from '@/utils/request'
import type { FieldDef, PaperMarginCode, PaperOrientationCode, PaperSizeCode, TemplateBrief, TemplateDraftPreview, TemplateForm, TemplateItem, TemplateVersionItem } from '@/types/contract'

/** 仅 SUCCEEDED 状态附带可编辑预览，runId 用于定位生成记录。 */
interface TemplateAiDraftResult {
  runId: string
  status: 'SUCCEEDED' | 'INVALID_OUTPUT' | 'FAILED'
  draft?: TemplateDraftPreview | null
}

/**
 * 合同模板 API
 */
export const templateApi = {
  page: (params: {
    pageNum: number
    pageSize: number
    name?: string
    categoryId?: string
    status?: number
  }) => request.get<PageResult<TemplateItem>>('/contract/template/list', { params }).then(res => res.data),

  listEnabled: () =>
    request.get<TemplateBrief[]>('/contract/template/list-enabled').then(res => res.data),

  create: (data: TemplateForm) =>
    request.post<string>('/contract/template', data).then(res => res.data),

  /** 根据启用的叶子分类和需求起草模板，返回预览与运行状态。 */
  generateDraft: (data: { categoryId: string; requirements: string }) =>
    request.post<TemplateAiDraftResult>('/contract/template/draft-preview', data, { timeout: 65000 }).then(res => res.data),

  /** 为现有模板生成正文预览，服务端从模板读取分类，提交预览不会保存版本。 */
  generateEditorDraft: (templateId: string, data: { requirements: string }) =>
    request.post<TemplateAiDraftResult>(`/contract/template/${templateId}/draft-preview`, data, { timeout: 65000 }).then(res => res.data),

  /** 在用户确认后一起保存草稿模板和首版，返回新模板 ID。 */
  createWithVersion: (data: { template: TemplateForm; version: { contentHtml: string; fieldDefs: FieldDef[]; changeLog?: string } }) =>
    request.post<string>('/contract/template/with-version', data).then(res => res.data),

  update: (data: TemplateForm & { id: string }) =>
    request.put('/contract/template', data),

  /** 仅更新纸张配置（编辑器内调整） */
  updatePaper: (data: { id: string; paperSize: PaperSizeCode; customWidthMm?: number; customHeightMm?: number; paperOrientation?: PaperOrientationCode; marginPreset?: PaperMarginCode }) =>
    request.put('/contract/template/paper', data),

  changeStatus: (id: string, status: number) =>
    request.put('/contract/template/status', { id, status }),

  detail: (id: string) =>
    request.get<TemplateItem>(`/contract/template/${id}`).then(res => res.data),

  pageVersions: (id: string, params: { pageNum: number; pageSize: number }) =>
    request.get<PageResult<TemplateVersionItem>>(`/contract/template/${id}/versions`, { params })
      .then(res => res.data),

  getVersion: (versionId: string) =>
    request.get<TemplateVersionItem>(`/contract/template/version/${versionId}`).then(res => res.data),

  saveVersion: (templateId: string, data: { contentHtml: string; fieldDefs: FieldDef[]; changeLog?: string }) =>
    request.post<string>(`/contract/template/${templateId}/version`, data).then(res => res.data),

  updateFieldDefs: (versionId: string, fieldDefs: FieldDef[]) =>
    request.put(`/contract/template/version/${versionId}/field-defs`, { fieldDefs }),

  setCurrentVersion: (versionId: string) =>
    request.put(`/contract/template/version/${versionId}/set-current`),

  remove: (id: string) => request.delete(`/contract/template/${id}`)
}
