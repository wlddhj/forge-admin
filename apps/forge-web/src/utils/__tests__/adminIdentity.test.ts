import { describe, expect, it } from 'vitest'
import {
  adminIdentityLabel, canAssignRole, canDiagnoseWorkflow, canEditRole, isAdmin, isPlatformAdmin, isTenantAdmin
} from '../adminIdentity'

describe('管理员身份与业务授权边界', () => {
  const tenant = { accountType: 0, roles: ['tenant_admin'] }
  const ordinary = { accountType: 0, roles: ['SUPER_ADMIN'] }
  const platform = { accountType: 2, roles: ['TENANT_ADMIN'] }

  it('角色编码、旧版管理员和平台账号对应不同的管理身份', () => {
    expect(isTenantAdmin(tenant)).toBe(true)
    expect(isTenantAdmin({ accountType: 1 })).toBe(true)
    expect(isTenantAdmin(platform)).toBe(false)
    expect(isPlatformAdmin(tenant)).toBe(false)
    expect(isPlatformAdmin(platform)).toBe(true)
    expect(adminIdentityLabel(tenant)).toBe('租户管理员')
    expect(adminIdentityLabel(platform)).toBe('平台超级管理员')
    expect(adminIdentityLabel(ordinary)).toBe('普通用户')
  })

  it('角色名不能伪造平台身份，缺失类型或未加载身份时不显示管理员入口', () => {
    expect(isAdmin(ordinary)).toBe(false)
    expect(isAdmin({ roles: ['TENANT_ADMIN'] })).toBe(false)
    expect(isAdmin(null)).toBe(false)
    expect(adminIdentityLabel(undefined)).toBe('')
    expect(canAssignRole(ordinary, 'TENANT_ADMIN')).toBe(false)
  })

  it('租户管理员可授权本租户成员，但不能修改共享定义或分配平台角色', () => {
    expect(canAssignRole(tenant, 'TENANT_ADMIN')).toBe(true)
    expect(canEditRole(tenant, 'TENANT_ADMIN')).toBe(false)
    expect(canAssignRole(tenant, 'SUPER_ADMIN')).toBe(false)
    expect(canEditRole(platform, 'TENANT_ADMIN')).toBe(true)
    expect(canAssignRole(platform, 'SUPER_ADMIN')).toBe(true)
  })

  it('工作流排查资格不会改变平台或租户身份', () => {
    const workflow = { accountType: 0, roles: ['WORKFLOW_ADMIN'] }
    expect(canDiagnoseWorkflow(workflow)).toBe(true)
    expect(canDiagnoseWorkflow(tenant)).toBe(true)
    expect(canDiagnoseWorkflow(platform)).toBe(true)
    expect(isAdmin(workflow)).toBe(false)
    expect(canDiagnoseWorkflow(ordinary)).toBe(false)
  })
})
