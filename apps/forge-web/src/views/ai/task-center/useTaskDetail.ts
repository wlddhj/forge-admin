import { computed, onScopeDispose, ref, shallowRef, watch, type Ref } from 'vue'
import { taskCenterApi, type TaskDetail, type TaskKey } from '@/api/ai/taskCenter'

/** 服务端只返回可见窗口内的事件。游标失效要丢弃旧历史，重复帧按精确序号合并。 */
export function mergeDetail(previous: TaskDetail | undefined, next: TaskDetail): TaskDetail {
  const retained = next.reset || !previous ? [] : previous.events
  const events = new Map(retained.map(event => [event.sequence, event]))
  for (const event of next.events) events.set(event.sequence, event)
  return { ...next, events: [...events.values()].sort((a, b) =>
    a.sequence.length - b.sequence.length || a.sequence.localeCompare(b.sequence)).slice(-100) }
}

/** 仅跟踪打开的任务。普通请求与订阅共享本轮取消信号，旧响应不能覆盖刷新后的数据或其他尝试。 */
export function useTaskDetail(key: Ref<TaskKey | undefined>, changed: () => void, revoked?: () => void) {
  const detail = shallowRef<TaskDetail>()
  const loading = ref(false)
  const connection = ref<'idle' | 'live' | 'retrying' | 'offline' | 'unavailable'>('idle')
  const active = computed(() => ['RUNNING', 'QUEUED', 'WAITING_APPROVAL'].includes(detail.value?.row.state ?? ''))
  let request: AbortController | undefined
  let unsubscribe: (() => void) | undefined
  let timer: ReturnType<typeof setTimeout> | undefined
  let failures = 0

  function stop() {
    request?.abort()
    unsubscribe?.()
    unsubscribe = undefined
    clearTimeout(timer)
    loading.value = false
  }

  // 撤权或失去记录时立即清空，禁止用旧动作继续提交。
  function unavailable() {
    stop()
    detail.value = undefined
    connection.value = 'unavailable'
    revoked?.()
    changed()
  }

  // 正常换连接也先补读一次，以覆盖两条连接之间发生的终态并走常规令牌刷新。
  function reconnect(interrupted: boolean) {
    if (interrupted && ++failures > 3) {
      connection.value = 'offline'
      return
    }
    if (interrupted) connection.value = 'retrying'
    timer = setTimeout(() => void load(), interrupted ? 1000 * 2 ** (failures - 1) : 300)
  }

  async function load() {
    stop()
    const target = key.value
    if (!target) return
    const controller = new AbortController()
    const { signal } = controller
    request = controller
    loading.value = true

    function accept(snapshot: TaskDetail) {
      if (signal.aborted) return
      if (snapshot.row.source !== target?.source || String(snapshot.row.recordId) !== String(target.recordId)) {
        unavailable()
        return
      }
      const old = detail.value?.row
      if (old?.runId && !snapshot.row.runId) revoked?.()
      detail.value = mergeDetail(detail.value, snapshot)
      if (old && (old.state !== snapshot.row.state || old.completed !== snapshot.row.completed
        || old.runId !== snapshot.row.runId)) changed()
      if (!active.value) {
        connection.value = 'idle'
        stop()
      }
    }

    try {
      const data = await taskCenterApi.detail(target, detail.value?.cursor ?? '', signal)
      if (signal.aborted) return
      accept(data)
      if (signal.aborted) return
      unsubscribe = taskCenterApi.follow(target, data.cursor, {
        update(snapshot) {
          if (signal.aborted) return
          connection.value = 'live'
          accept(snapshot)
        },
        revoked() { if (!signal.aborted) unavailable() },
        end(interrupted) {
          if (signal.aborted || !active.value) return
          // 仅完整结束的一轮才重置失败计数，避免代理每次收到首帧就断开时无限重连。
          if (!interrupted) failures = 0
          reconnect(interrupted)
        }
      })
    } catch (error) {
      if (signal.aborted) return
      // 只有确定未收到 HTTP 应答的网络中断才允许保留游标，业务拒绝一律清除。
      if (error && typeof error === 'object' && 'isAxiosError' in error && !('response' in error && error.response)) {
        reconnect(true)
      } else {
        unavailable()
      }
    } finally {
      if (!signal.aborted) loading.value = false
    }
  }

  /** 手动刷新可随时打断退避或卡住的连接，并从最近收到的游标继续。 */
  function refresh() {
    failures = 0
    connection.value = 'idle'
    void load()
  }
  watch(key, () => {
    detail.value = undefined
    refresh()
  }, { immediate: true, flush: 'sync' })
  onScopeDispose(stop)
  return { detail, loading, connection, active, refresh }
}
