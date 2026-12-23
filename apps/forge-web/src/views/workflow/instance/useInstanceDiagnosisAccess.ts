import { useBusinessAiStore } from '@/stores/businessAi'
import { computed } from 'vue'
import { hasAllPermissions } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { canDiagnoseWorkflow } from '@/utils/adminIdentity'

/** 已完成诊断报告保留原权限，不依赖当前是否允许新诊断。 */
export function useDiagnosisReportAccess() {
  const user = useUserStore()
  return computed(() => canDiagnoseWorkflow(user.userInfo) &&
    hasAllPermissions(['workflow:instance:query', 'workflow:callback:query']))
}

/** 列表与详情共用诊断按钮权限，服务端仍校验当前租户和实例权限。 */
export function useInstanceDiagnosisAccess() {
  const businessAi = useBusinessAiStore()
  const canRead = useDiagnosisReportAccess()
  return computed(() => businessAi.enabled && canRead.value)
}

/** 进度摘要需要流程查询权限和只读排查资格，具体资源权限在服务端复核。 */
export function useInstanceProgressAccess() {
  const userStore = useUserStore()
  const businessAi = useBusinessAiStore()
  return computed(() =>
    businessAi.enabled && hasAllPermissions(['workflow:instance:query']) && canDiagnoseWorkflow(userStore.userInfo)
  )
}
