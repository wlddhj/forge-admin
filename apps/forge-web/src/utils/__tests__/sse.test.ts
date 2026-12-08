import { afterEach, expect, it, vi } from 'vitest'
import { createSSE } from '../sse'

vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ token: 'test-session', tenantId: 17 })
}))

afterEach(() => {
  vi.unstubAllGlobals()
})

function serveFrames(frames: string) {
  const fetch = vi.fn(async () => new Response(frames))
  vi.stubGlobal('fetch', fetch)
  return fetch
}

it('流式会话携带租户标识并在收到提交确认时完成', async () => {
  const fetch = serveFrames('data: {"messageId":"42"}\n\ndata: [DONE]\n\n')
  const onDone = vi.fn()
  const onError = vi.fn()
  await createSSE().connectPost('/ai/chat/message/stream', { conversationId: 8 }, {
    requireDoneFrame: true, onDone, onError
  })
  expect(fetch).toHaveBeenCalledWith('/admin-api/ai/chat/message/stream', expect.objectContaining({
    headers: expect.objectContaining({ 'X-Tenant-Id': '17' })
  }))
  expect(onDone).toHaveBeenCalledTimes(1)
  expect(onError).not.toHaveBeenCalled()
})

it('流提前断开时不触发已保存回调', async () => {
  serveFrames('data: {"content":"部分正文"}\n\n')
  const onDone = vi.fn()
  const onError = vi.fn()
  await createSSE().connectPost('/ai/chat/message/stream', { conversationId: 8 }, {
    requireDoneFrame: true, onDone, onError
  })
  expect(onDone).not.toHaveBeenCalled()
  expect(onError).toHaveBeenCalledWith(new Error('回复连接已中断'))
})
