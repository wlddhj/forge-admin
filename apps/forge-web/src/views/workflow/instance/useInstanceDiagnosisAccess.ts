import { computed } from 'vue'
import { hasAllPermissions } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { canDiagnoseWorkflow } from '@/utils/adminIdentity'

/** 列表与详情共用诊断按钮权限，服务端仍校验当前租户和实例权限。 */
export function useInstanceDiagnosisAccess() {
  const canSummarize = useInstanceProgressAccess()
  return computed(() => canSummarize.value && hasAllPermissions(['workflow:callback:query']))
}

/** 进度摘要需要流程查询权限和只读排查资格，具体资源权限在服务端复核。 */
export function useInstanceProgressAccess() {
  const userStore = useUserStore()
  return computed(() =>
    hasAllPermissions(['workflow:instance:query']) && canDiagnoseWorkflow(userStore.userInfo)
  )
}
