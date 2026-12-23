import { onBeforeUnmount, onDeactivated, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { agentTaskApi, type AgentTask } from '@/api/ai/agentTask'
import { useUserStore } from '@/stores/user'

/** 业务结果只允许进入随前端发布的业务页面，路由不携带正文、对象键和用户身份。 */
const pages = {
  'ai-evaluation': '/ai/evaluation',
  'contract-review': '/contract/contract',
  'contract-template-long-draft': '/contract/template',
  'workflow-batch-diagnosis': '/workflow/instance'
}
type ResultType = keyof typeof pages

/** 只约束业务任务的重试，已完成任务仍可按原路由打开。 */
export function isBusinessTask(type?: string | null) {
  return type === 'contract-review' || type === 'contract-template-long-draft' || type === 'workflow-batch-diagnosis'
}

/** 返回已登记任务的结果页，未知类型不导航。 */
export function taskResultPath(type?: string | null): string | undefined {
  return type && Object.prototype.hasOwnProperty.call(pages, type) ? pages[type as ResultType] : undefined
}

/**
 * 原业务页按编号重新查询任务，再调用原结果接口。先验证来源和归属，不能按列表序号或最近一项猜测。
 * 租户、用户或页面切换后取消旧请求并清除弹窗，保留同一页面的其他查询参数。
 */
export function useTaskResult<T>(type: ResultType, read: (task: AgentTask, signal: AbortSignal) => Promise<T>) {
  const user = useUserStore()
  const router = useRouter()
  const route = useRoute()
  const result = shallowRef<{ task: AgentTask; data: T }>()
  const visible = ref(false)
  let pending: AbortController | undefined
  function clear() {
    pending?.abort()
    pending = undefined
    result.value = undefined
    visible.value = false
  }

  watch([() => user.tenantId, () => user.userInfo?.userId, () => user.userInfo?.permissions, () => route.path],
    clear, { flush: 'sync' })
  onDeactivated(clear)
  onBeforeUnmount(clear)
  watch(() => route.path === pages[type] ? route.query.aiTask : undefined, async (id, _, cleanup) => {
    if (id === undefined) return
    clear()
    const request = new AbortController()
    pending = request
    cleanup(() => request.abort())
    try {
      if (typeof id !== 'string' || !/^[1-9]\d*$/.test(id) || route.query.aiApp !== undefined) {
        ElMessage.warning('任务链接无效')
        return
      }
      const task = await agentTaskApi.get(id, type, request.signal)
      if (request.signal.aborted) return
      if (String(task.id) !== id || task.type !== type || task.status !== 'SUCCEEDED') {
        ElMessage.warning('该任务没有可查看的结果')
        return
      }
      const data = await read(task, request.signal)
      if (request.signal.aborted) return
      result.value = { task, data }
      visible.value = true
    } catch {
      // 业务接口统一提示无权访问或结果不可用。不能退回展示其他任务。
    } finally {
      if (!request.signal.aborted && route.path === pages[type] && route.query.aiTask === id) {
        const query = { ...route.query }
        delete query.aiTask
        void router.replace({ path: route.path, query, hash: route.hash })
      }
    }
  }, { immediate: true })
  return { result, visible }
}
