import type { UserInfo } from '@/types/auth'

type Identity = Partial<Pick<UserInfo, 'accountType' | 'roles'>> | null | undefined

/** 平台身份只认账号类型，不能从菜单权限、角色名或登录名推断。以下判断只控制界面。 */
export const isPlatformAdmin = (user: Identity): boolean => user?.accountType === 2

/** 租户管理员包括历史类型 1 和持有有效 TENANT_ADMIN 角色的普通账号。 */
export const isTenantAdmin = (user: Identity): boolean =>
  user?.accountType === 1 || (user?.accountType === 0 && !!user.roles?.some(code => code?.toUpperCase() === 'TENANT_ADMIN'))

/** 仅在两类管理员都可使用的入口调用，操作权限仍须单独检查。 */
export const isAdmin = (user: Identity): boolean => isPlatformAdmin(user) || isTenantAdmin(user)

/** 个人中心展示当前登录身份，角色授权账号的身份会随角色变更。 */
export const adminIdentityLabel = (user: Identity): string => {
  if (!user) return ''
  if (isPlatformAdmin(user)) return '平台超级管理员'
  return isTenantAdmin(user) ? '租户管理员' : '普通用户'
}

/** 流程排查的只读身份条件，不授予代办审批资格。 */
export const canDiagnoseWorkflow = (user: Identity): boolean =>
  isAdmin(user) || !!user?.roles?.some(code => ['admin', 'workflow_admin'].includes(code?.toLowerCase()))

/** 仅过滤成员分配入口。内置角色的共享定义和菜单另由平台维护。 */
export function canAssignRole(user: Identity, roleCode: string): boolean {
  if (!user || !roleCode) return false
  if (roleCode.toUpperCase() === 'SUPER_ADMIN') return isPlatformAdmin(user)
  if (roleCode.toUpperCase() === 'TENANT_ADMIN') return isAdmin(user)
  return true
}

/** 共享管理员角色的定义与成员分配采用不同的授权条件。 */
export const canEditRole = (user: Identity, roleCode: string): boolean =>
  !!user && !!roleCode && (isPlatformAdmin(user) || !['TENANT_ADMIN', 'SUPER_ADMIN'].includes(roleCode.toUpperCase()))
