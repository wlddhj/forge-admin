import { afterEach, expect, it, vi } from 'vitest'
import { botIdentityApi, type BotIdentity } from '../botIdentity'

const post = vi.hoisted(() => vi.fn())
vi.mock('@/utils/request', () => ({ request: { post } }))

afterEach(() => {
  vi.unstubAllGlobals()
  post.mockReset()
})

it('每次确认只传身份版本、快照和单次编号，内网 HTTP 无 randomUUID 时仍可用', async () => {
  const binding = { code: 'mcp_list_commits_0123456789abcdef0123', serviceRevision: 7 }
  const row: BotIdentity = {
    id: '9007199254740999', name: '项目日报', enabled: true, dailyLimit: 3, used: 0, revision: 4, invalidCount: 0, bindings: [binding]
  }
  vi.stubGlobal('crypto', { getRandomValues: crypto.getRandomValues.bind(crypto) })
  post.mockResolvedValue({ data: { success: true, message: '验证成功' } })
  await botIdentityApi.trial(row, binding)
  expect(post).toHaveBeenCalledTimes(1)
  expect(post).toHaveBeenCalledWith('/ai/bot/identities/9007199254740999/trial', {
    revision: 4, binding, requestId: expect.stringMatching(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  }, { timeout: 70000 })
  post.mockRejectedValue(new Error('timeout'))
  await expect(botIdentityApi.trial(row, binding)).rejects.toThrow('timeout')
  expect(post).toHaveBeenCalledTimes(2)
  expect(post.mock.calls[0][1].requestId).not.toBe(post.mock.calls[1][1].requestId)
})
