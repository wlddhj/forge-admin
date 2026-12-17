import { request } from '@/utils/request'

/** 单个绑定角色。active 指角色本身启用，停用时没有可参与计算的数据范围。 */
export interface DiagnosedRole {
  id: number
  name: string
  code: string
  active: boolean
  scope?: string | null
}

/** 角色授予的菜单权限来源。同一码值的不同来源分别判定，reason 为空表示本来源生效。 */
export interface PermissionSource {
  roleId: number
  menuId: number
  menuName: string
  permission: string
  reason?: string | null
}

/** 服务端即时诊断结果。数据范围使用 sys_data_scope 码值，账号停用时不授予管理身份和权限。 */
export interface PermissionDiagnosis {
  userId: number
  username: string
  tenantId: number
  /** 0 角色授权、1 历史管理员、2 平台超管。 */
  accountType: number
  enabled: boolean
  platformAdmin: boolean
  tenantAdmin: boolean
  /** 转换历史类型时保留的管理角色，与账号是否停用分别判断。 */
  tenantAdminRole: boolean
  dataScope?: string | null
  departmentIds: number[]
  roles: DiagnosedRole[]
  permissions: string[]
  sources: PermissionSource[]
}

/** 按用户主键实时诊断。无权或用户不存在时不使用任何本地回显。 */
export const diagnoseUser = (id: number) =>
  request.get<PermissionDiagnosis>(`/system/user/${id}/permission-diagnosis`).then(res => res.data)

/** 仅供平台管理员确认单个历史账号退出兼容模式，服务端再次校验预览时的角色状态。 */
export const retireLegacyAdmin = (id: number, expectedTenantAdminRole: boolean) =>
  request.put(`/system/user/${id}/retire-legacy`, null, { params: { expectedTenantAdminRole } })
