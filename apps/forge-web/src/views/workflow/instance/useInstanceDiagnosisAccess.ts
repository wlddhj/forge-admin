import { computed } from 'vue'
import { hasAllPermissions } from '@/directives/permission'
import { useUserStore } from '@/stores/user'

/** 列表与详情共用诊断按钮权限，服务端仍校验当前租户和实例权限。 */
export function useInstanceDiagnosisAccess() {
  const userStore = useUserStore()
  return computed(() => {
    const user = userStore.userInfo
    return hasAllPermissions(['workflow:instance:query', 'workflow:callback:query']) &&
      (user?.accountType === 1 || user?.accountType === 2 ||
        user?.roles?.some(role => ['admin', 'workflow_admin'].includes(role.toLowerCase())))
  })
}
