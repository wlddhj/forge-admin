import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { useBusinessAiStore } from '@/stores/businessAi'
import { getBusinessAiStatus } from '@/api/ai/businessEntry'

vi.mock('@/api/ai/businessEntry', () => ({ getBusinessAiStatus: vi.fn() }))
const status = vi.mocked(getBusinessAiStatus)

beforeEach(() => {
  vi.useFakeTimers()
  setActivePinia(createPinia())
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false)
  status.mockReset()
})

afterEach(() => {
  useBusinessAiStore().bindSession('')
  vi.restoreAllMocks()
  vi.useRealTimers()
})

it('首次隐藏、合并查询、前台按分钟更新，异常时撤下，变更后主动复核', async () => {
  status.mockResolvedValueOnce(true).mockRejectedValueOnce(new Error('timeout')).mockResolvedValue(true)
  const store = useBusinessAiStore()
  store.bindSession('1/1')
  expect(store.enabled).toBe(false)
  await Promise.all([store.refresh(), store.refresh()])
  expect(store.enabled).toBe(true)
  expect(status).toHaveBeenCalledTimes(1)
  await vi.advanceTimersByTimeAsync(60_000)
  expect(store.enabled).toBe(false)
  store.invalidate()
  expect(await store.refresh()).toBe(true)
  expect(status).toHaveBeenCalledTimes(3)
})

it('切换租户、退出后晚到的旧请求不能重新展示入口', async () => {
  let finish!: (enabled: boolean) => void
  status.mockReturnValueOnce(new Promise(resolve => { finish = resolve })).mockResolvedValue(false)
  const store = useBusinessAiStore()
  store.bindSession('1/1')
  const old = store.refresh()
  store.bindSession('1/2')
  expect(status.mock.calls[0][0].aborted).toBe(true)
  await store.refresh()
  finish(true)
  await old
  expect(store.enabled).toBe(false)
  store.bindSession('')
  await vi.advanceTimersByTimeAsync(120_000)
  expect(status).toHaveBeenCalledTimes(2)
})

it('后台暂停刷新，恢复前台时复核过期状态', async () => {
  status.mockResolvedValue(true)
  const store = useBusinessAiStore()
  store.bindSession('1/1')
  await store.refresh()
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(true)
  await vi.advanceTimersByTimeAsync(120_000)
  expect(status).toHaveBeenCalledTimes(1)
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false)
  document.dispatchEvent(new Event('visibilitychange'))
  await store.refresh()
  expect(status).toHaveBeenCalledTimes(2)
})
