import { hasPermission } from '@/directives/permission'

/** 只识别随应用发布的 GitHub 巡检，流程岗位仍使用负责人权限。 */
export const GITHUB_PROJECT = 'github-project-inspection'

/** 身份管理和工作流岗位编辑是两组独立的权限。 */
export const canBindIdentity = () =>
  ['ai:bot:query', 'ai:bot:identity', 'ai:mcp:query', 'ai:mcp:manage'].every(code => hasPermission(code))

/** 自动执行与试跑都可能发出 GitHub 请求，权限不足时仍允许负责人暂停、取消。 */
export const canQueryProject = () => canBindIdentity() && hasPermission('ai:mcp:debug')
