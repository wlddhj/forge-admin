import { request } from '@/utils/request'
import type { PageResult } from '@/utils/request'
import type { FieldDef, PaperMarginCode, PaperOrientationCode, PaperSizeCode, TemplateBrief, TemplateDraftPreview, TemplateForm, TemplateItem, TemplateVersionItem } from '@/types/contract'

/** 仅 SUCCEEDED 状态附带可编辑预览，runId 用于定位生成记录。 */
interface TemplateAiDraftResult {
  runId: string
  status: 'SUCCEEDED' | 'INVALID_OUTPUT' | 'FAILED'
  draft?: TemplateDraftPreview | null
}

/** 分章起草的章数可选 4 至 10，按当前模板或新模板分类发起。 */
type LongDraftRequest = { chapterCount: number; requirements: string } & ({ templateId: string } | { categoryId: string })

/** 后台起草任务的状态与进度，创建时间为毫秒时间戳。模板 ID 为空表示新模板。 */
export interface TemplateDraftTask {
  id: string
  templateId?: string | null
  categoryId: string
  name: string
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  completedChapters: number
  chapterCount: number
  message: string
  runId?: string | null
  createTime: number
}

/** 查询现有模板的任务，或选择性按分类查询新模板任务。 */
export type TemplateDraftTaskScope = { templateId?: string; categoryId?: string }

const draftTaskPath = (scope: TemplateDraftTaskScope) =>
  `/contract/template${scope.templateId ? `/${scope.templateId}` : ''}/long-draft/tasks`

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

  /** 提交长稿后台任务，关闭弹窗后服务端继续生成。 */
  submitLongDraftTask: (data: LongDraftRequest) => {
    const { chapterCount, requirements } = data
    const scope = 'templateId' in data ? { templateId: data.templateId } : { categoryId: data.categoryId }
    const body = { chapterCount, requirements, categoryId: scope.categoryId }
    return request.post<TemplateDraftTask>(draftTaskPath(scope), body).then(res => res.data)
  },

  /** 查询本人最近的任务进度。取消请求只停止本次查询。 */
  listLongDraftTasks: (scope: TemplateDraftTaskScope, signal?: AbortSignal) =>
    request.get<TemplateDraftTask[]>(draftTaskPath(scope), { params: { categoryId: scope.categoryId }, signal, silent: true })
      .then(res => res.data),

  /** 将本人在对应模板范围的失败任务重新排队，保留任务 ID 和已保存的章节。 */
  retryLongDraftTask: (task: Pick<TemplateDraftTask, 'id' | 'templateId'>) =>
    request.post<TemplateDraftTask>(`${draftTaskPath({ templateId: task.templateId ?? undefined })}/${task.id}/retry`)
      .then(res => res.data),

  /** 按任务 ID 读取已完成的可编辑初稿，由编辑器继续处理保存。 */
  getLongDraftPreview: (id: string, signal?: AbortSignal) =>
    request.get<TemplateDraftPreview>(`/contract/template/long-draft/tasks/${id}/preview`, { signal }).then(res => res.data),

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
