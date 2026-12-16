import { inject, type InjectionKey } from 'vue'
import { skillApi, tenantSkillApi } from '@/api/ai/skill'

/** 由租户页面在组件树根部指定，抽屉与弹窗共享同一范围。 */
export const tenantCenterKey: InjectionKey<boolean> = Symbol('tenantSkillCenter')

/** 目录、正文、试跑、审批和版本管理都使用当前入口对应的接口与权限前缀。 */
export function useSkillCenter() {
  const tenant = inject(tenantCenterKey, false)
  return {
    tenant,
    skillApi: tenant ? tenantSkillApi : skillApi,
    permission: (action: string) => (tenant ? 'ai:tenant-skill:' : 'ai:skill:') + action
  }
}
