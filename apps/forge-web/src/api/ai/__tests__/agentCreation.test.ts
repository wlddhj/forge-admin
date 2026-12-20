import { ElMessage } from 'element-plus'
import { expect, it, vi } from 'vitest'
import service, { request } from '@/utils/request'
import { agentCreationApi } from '../agentCreation'

vi.mock('@/stores/user', () => ({ useUserStore: () => ({ tenantId: 7 }) }))
vi.mock('@/stores/permission', () => ({ usePermissionStore: vi.fn() }))
vi.mock('@/stores/tabs', () => ({ useTabsStore: vi.fn() }))
vi.mock('@/router', () => ({ default: {}, resetRouter: vi.fn() }))

it('向导试跑保留失败响应的业务码和用量，不重复弹窗、重发请求或改变其他静默请求', async () => {
  const data = { fingerprint: 'preview-1', reason: 'OUTPUT_LIMIT', inputTokens: 393, outputTokens: 512, maxTokens: 512 }
  const original = service.defaults.adapter
  const toast = vi.spyOn(ElMessage, 'error')
  const draft = {
    template: 'github', agentName: '变更摘要', description: '', systemPrompt: '列出依据',
    modelId: null, maxSteps: 6, skillBindings: []
  }
  const calls: string[] = []
  // 只替换传输层，保留实际请求和响应拦截器。
  service.defaults.adapter = async config => {
    calls.push(config.url!)
    return { config, headers: {}, status: 200, statusText: 'OK', data: { code: 422, message: '已截断', data } }
  }
  try {
    await expect(agentCreationApi.trial(draft, 'preview-1', '虚构变更')).rejects.toMatchObject({ code: 422, data })
    expect(calls).toEqual(['/ai/agent/creation/trial'])
    await expect(request.post('/unrelated', {}, { silent: true })).rejects.not.toHaveProperty('data')
    expect(toast).not.toHaveBeenCalled()
  } finally {
    service.defaults.adapter = original
    toast.mockRestore()
  }
})
