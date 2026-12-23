import { defineStore } from 'pinia'
import { ref } from 'vue'
import { getBusinessAiStatus } from '@/api/ai/businessEntry'

const interval = 60_000

/** 业务入口共享状态。仅在当前登录会话内有效，不缓存至浏览器存储。 */
export const useBusinessAiStore = defineStore('businessAi', () => {
  const enabled = ref(false)
  const revision = ref(0)
  // 管理员长时间停留在确认框时，身份变化也须使旧确认失效。
  const sessionVersion = ref(0)
  let identity = ''
  let freshUntil = 0
  let controller: AbortController | undefined
  let pending: Promise<boolean> | undefined
  let timer: ReturnType<typeof setTimeout> | undefined
  let channel: BroadcastChannel | undefined

  function resetRequest() {
    clearTimeout(timer)
    controller?.abort()
    controller = undefined
    pending = undefined
    freshUntil = 0
  }

  /** 同会话合并读取。旧响应即使在取消后到达也不能更新下一次请求。 */
  function refresh(): Promise<boolean> {
    if (!identity) return Promise.resolve(false)
    if (pending) return pending
    if (Date.now() < freshUntil) return Promise.resolve(enabled.value)
    const request = new AbortController()
    controller = request
    pending = getBusinessAiStatus(request.signal).catch(() => false).then(value => {
      if (controller !== request) return false
      pending = undefined
      controller = undefined
      freshUntil = Date.now() + interval
      clearTimeout(timer)
      timer = setTimeout(resume, interval)
      enabled.value = value
      revision.value++
      return value
    })
    return pending
  }

  function resume() {
    if (!document.hidden) void refresh()
  }

  /** 变更后丢弃旧请求。标签页只传失效信号，接收方独立向服务端复核。 */
  function invalidate(broadcast = true) {
    resetRequest()
    if (broadcast) channel?.postMessage('invalidate')
    resume()
  }

  /** 由根组件同步切换身份，退出时立即隐藏并释放计时器和跨页监听。 */
  function bindSession(key: string) {
    if (key === identity) return
    resetRequest()
    identity = key
    enabled.value = false
    sessionVersion.value++
    channel?.close()
    channel = undefined
    window.removeEventListener('focus', resume)
    document.removeEventListener('visibilitychange', resume)
    if (!key) return
    if (typeof BroadcastChannel === 'function') {
      try {
        channel = new BroadcastChannel('forge-business-ai')
        channel.onmessage = event => {
          if (event.data === 'invalidate') invalidate(false)
        }
      } catch {
        // 部分浏览器隐私设置禁止跨标签通信，继续依赖前台定时复核。
        channel = undefined
      }
    }
    window.addEventListener('focus', resume)
    document.addEventListener('visibilitychange', resume)
    resume()
  }

  return { enabled, revision, sessionVersion, refresh, invalidate, bindSession }
})
