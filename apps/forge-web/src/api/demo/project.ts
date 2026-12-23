import { request, type PageResult } from '@/utils/request'
import type { ProjectItem, ProjectSubmitRequest } from '@/types/project'

/**
 * 项目立项 API（业务示例模块，接入工作流示例）
 */
export const projectApi = {
  /** 分页查询，pendingForMe 由服务端在分页前匹配本人活动任务。 */
  page: (params: { pageNum: number; pageSize: number; projectName?: string; approveStatus?: string; pendingForMe?: boolean }) =>
    request.get<PageResult<ProjectItem>>('/demo/project/list', { params }).then(res => res.data),
  /** 业务列表详情，使用立项查询权限。详情组件自行处理加载失败及取消。 */
  detail: (id: string, signal?: AbortSignal) =>
    request.get<ProjectItem>(`/demo/project/${id}`, { signal, silent: !!signal }).then(res => res.data),
  /** 审批预览仅可读取当前实例绑定的立项，不要求审批人具备业务菜单权限。 */
  preview: (id: string, instanceId: string, signal: AbortSignal) =>
    request.get<ProjectItem>(`/demo/project/${id}/preview/${instanceId}`, { signal, silent: true }).then(res => res.data),
  submit: (data: ProjectSubmitRequest) =>
    request.post<string>('/demo/project/submit', data).then(res => res.data),
  cancel: (id: string) =>
    request.post(`/demo/project/${id}/cancel`)
}
