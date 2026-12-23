import { useBusinessAiStore } from '@/stores/businessAi'
import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { applicationApi } from '@/api/ai/application'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'

/** 只映射随前端发布的站内页面。目录数据、地址栏和个人收藏均不能指定跳转 URL。 */
export function applicationPath(key: string): string | undefined {
  if (/^(agent|team):[1-9]\d*$/.test(key)) return '/ai/chat'
  // 模板只允许合法的业务 Agent 编码。岗位页再次核验当前目录和可选模板，不能指定其他路径。
  if (key === 'bot:mine' || /^template:[a-zA-Z0-9_.-]{1,50}$/.test(key)) return '/ai/bot'
  switch (key) {
    case 'business:contract-review': return '/contract/contract'
    case 'business:contract-template-draft': return '/contract/template'
    case 'business:workflow-callback-diagnosis': return '/workflow/instance'
    default: return undefined
  }
}

/**
 * 目标页面消费一次应用中心导航。缓存页面重新进入也要复核目录。
 * 业务页提供 fallback，旧收藏或入口关闭时仍加载普通列表。
 * prepare 在异步校验前阻止默认预选，返回 false 可保护未发送的草稿。
 * open 若需等待页面数据，须在更新界面前检查 current，只有确实定位成功才返回 true。
 */
export function useApplicationEntry(
  path: string,
  open: (key: string, current: () => boolean) => boolean | Promise<boolean>,
  prepare?: () => boolean,
  fallback?: () => void
) {
  const route = useRoute()
  const router = useRouter()
  const user = useUserStore()
  const businessAi = useBusinessAiStore()
  const requested = computed(() => route.path === path && route.query.aiApp !== undefined)

  watch(() => route.path === path ? route.query.aiApp : undefined, async (key, _, cleanup) => {
    if (key === undefined) return
    let active = true
    cleanup(() => { active = false })
    const tenant = user.tenantId
    const account = user.userInfo?.userId
    const samePage = () => route.path === path && tenant === user.tenantId && account === user.userInfo?.userId
    const business = typeof key === 'string' && key.startsWith('business:')
    const onRoute = () => active && samePage() && route.query.aiApp === key
    const current = () => onRoute() && (!business || businessAi.enabled)
    let delegated = false
    try {
      if (prepare && !prepare()) return
      // 首次直达时合并根组件的状态请求，入口关闭不调用业务目录或登记访问。
      if (business && (!await businessAi.refresh() || !current())) return
      const allowed = typeof key === 'string' && applicationPath(key) === path && hasPermission('ai:application:query')
        && (await applicationApi.list()).entries.some(entry => entry.key === key)
      if (!current()) return
      if (!allowed) {
        ElMessage.warning('应用已停用或无权访问，请重新选择')
        return
      }
      // 通过目录校验后，列表刷新由目标页负责，避免空列表和权限变化时重复请求。
      delegated = true
      if (!await open(key, current)) {
        if (current()) ElMessage.warning('应用已停用或无权访问，请重新选择')
        return
      }
      if (!current()) return
      // 统计失败不影响已打开的页面，也不能让业务动作重试。
      void applicationApi.visit(key).catch(() => {
        if (samePage()) ElMessage.warning('最近使用记录未更新')
      })
    } catch {
      if (current()) ElMessage.error('应用加载失败，请返回应用中心重试')
    } finally {
      if (!delegated && onRoute()) fallback?.()
      // 仅移除本次导航参数，刷新原页面、切换标签时不重复打开弹窗或登记访问。
      if (active && route.path === path && route.query.aiApp === key) {
        const query = { ...route.query }
        delete query.aiApp
        void router.replace({ path, query, hash: route.hash })
      }
    }
  }, { immediate: true })

  return requested
}
