import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { reactive } from 'vue'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentTemplate } from '@/api/ai/agentCreation'
import AgentCreationEntry from '../AgentCreationEntry.vue'

const api = vi.hoisted(() => ({ templates: vi.fn(), preview: vi.fn(), trial: vi.fn(), publish: vi.fn(), models: vi.fn() }))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, accountType: 2, permissions: [] as string[] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/api/ai/agentCreation', () => ({ agentCreationApi: api }))
vi.mock('@/api/ai/agentCapability', () => ({ agentCapabilityApi: {} }))
vi.mock('@/api/ai/model', () => ({ AI_MODEL_TYPE_TEXT: 'text', modelApi: { list: api.models } }))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: false }) }))

const github: AgentTemplate = {
  code: 'github', name: '变更摘要', systemPrompt: '列出依据', description: '总结 PR', maxSteps: 6,
  sample: '虚构变更', skills: [{ name: '证据核对', ref: 'evidence-check@1' }],
  tools: [{ name: 'GitHub PR', setup: '另行授权', permissions: ['ai:mcp:invoke'] }]
}
const draft = { template: github.code, agentName: github.name, systemPrompt: github.systemPrompt, description: github.description,
  maxSteps: 6, modelId: null, skillBindings: ['evidence-check@1'] }
const view = {
  ...draft, fingerprint: 'preview-1', models: [{ node: 'decision', modelName: '测试模型', maxTokens: 2048 }],
  trialLimits: { timeoutSeconds: 20, maxTokens: 1024, lowReasoning: true },
  budget: { maxSteps: 6, timeoutSeconds: 30 }, phases: [], skills: github.skills, issues: []
}
const tested = {
  result: { fingerprint: 'preview-1', output: '模拟试跑答案', inputTokens: 9, outputTokens: 7 },
  receipt: 'one-use', expiresAt: Math.floor(Date.now() / 1000) + 600
}
const published = { id: '42', agentName: '变更摘要', agentCode: 'app-test' }
const page = new DOMWrapper(document.body)
const button = (label: string) => page.findAll('button').find(item => item.text() === label)!
let wrapper: VueWrapper

async function open() {
  wrapper = mount(AgentCreationEntry, { props: { tenantEnabled: true }, global: { plugins: [ElementPlus] } })
  await wrapper.get('button').trigger('click')
  await flushPromises()
}
async function preview() {
  await open()
  await button('下一步').trigger('click')
  await button('预览配置').trigger('click')
  await flushPromises()
}
async function trial() {
  await button('开始试跑').trigger('click')
  await flushPromises()
}
beforeEach(() => {
  vi.resetAllMocks()
  store.tenantId = 7
  store.userInfo = { userId: 71, accountType: 2, permissions: ['ai:agent:config', 'ai:agent:query', 'ai:agent:trial', 'ai:agent:run'] }
  api.templates.mockResolvedValue([github, { ...github, code: 'blank', name: '自定义', skills: [], tools: [] }])
  api.preview.mockResolvedValue(view)
  api.trial.mockResolvedValue(tested)
  api.publish.mockResolvedValue(published)
  vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
})
afterEach(() => {
  wrapper?.unmount()
  ElMessage.closeAll()
  vi.restoreAllMocks()
})

describe('从应用模板创建 Agent', () => {
  it('模板预览不调用模型或自动授权，用户确认试跑和启用后才创建一次', async () => {
    await preview()
    expect(api.models).not.toHaveBeenCalled()
    expect(api.preview.mock.calls[0][0]).toEqual(draft)
    expect(page.text()).toContain('ai:mcp:invoke')
    expect(page.text()).toContain('全部关闭')
    expect(page.text()).toContain('测试模型')
    expect(page.get('.limits').text()).toContain('最长 20 秒')
    expect(page.get('.limits').text()).toContain('输出上限 1024 token')
    expect(page.get('.limits').text()).toContain('低推理强度')
    expect(api.trial).not.toHaveBeenCalled()
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    await trial()
    expect(ElMessageBox.confirm).toHaveBeenCalledOnce()
    expect(api.trial).toHaveBeenCalledWith(draft, view.fingerprint, github.sample)
    expect(page.text()).toContain('模拟试跑答案')
    expect(page.get('.usage').text()).toContain('合计 16 token')
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    await page.get('.actions input[type=checkbox]').setValue(true)
    await button('创建并启用').trigger('click')
    await flushPromises()
    expect(api.publish).toHaveBeenCalledTimes(1)
    expect(api.publish).toHaveBeenCalledWith(draft, 'one-use')
    expect(wrapper.emitted('success')).toEqual([[published]])
  })

  it('额度用满但无正文时保留本次用量，清除前一次回答和启用凭证', async () => {
    api.preview.mockResolvedValueOnce({ ...view, trialLimits: { ...view.trialLimits, maxTokens: 512 } })
    await preview()
    expect(page.get('.limits').text()).toContain('输出上限 512 token')
    await trial()
    await page.get('.actions input[type=checkbox]').setValue(true)
    api.trial.mockRejectedValueOnce({
      code: 422, message: '不可展示的上游异常',
      data: { reason: 'EMPTY_OUTPUT', fingerprint: view.fingerprint, inputTokens: 393, outputTokens: 512, durationMs: 8502, maxTokens: 512 }
    })
    await trial()
    const answer = page.get('.answer').text()
    for (const text of ['未收到正文', '耗时 8502 毫秒', '输入 393 token', '输出 512 token', '合计 905 token', '成本与预算']) {
      expect(answer).toContain(text)
    }
    expect(answer).not.toContain('模拟试跑答案')
    expect(answer).not.toContain('不可展示的上游异常')
    expect(page.find('.actions input').exists()).toBe(false)
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    await page.get('#agent-trial-input').setValue('新样例')
    expect(page.find('.usage').exists()).toBe(false)
    expect(page.find('.failure').exists()).toBe(false)
  })

  it('模型超时且用量不全时区分零值和未知计数，不计算合计', async () => {
    api.trial.mockRejectedValueOnce({ code: 504, data: {
      fingerprint: view.fingerprint, reason: 'TIMEOUT', inputTokens: 0, outputTokens: null, durationMs: 20001
    } })
    await preview()
    await trial()
    expect(page.get('.failure').text()).toContain('模型响应超时')
    expect(page.get('.usage').text()).toContain('输入 0 token')
    expect(page.get('.usage').text()).toContain('输出 未返回')
    expect(page.get('.usage').text()).not.toContain('合计')
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
  })

  it.each([
    [{ code: 409 }, '刷新预览'],
    [{ response: { status: 403 } }, '试跑权限'],
    [{ code: 429 }, '预算'],
    [{ code: 'ECONNABORTED' }, '等待试跑结果超时'],
    [{ code: 422, data: { fingerprint: 'other', reason: 'OUTPUT_LIMIT', outputTokens: 512 } }, '刷新预览']
  ] as const)('未取得当前试跑的用量时只提示%s的处理方式', async (error, hint) => {
    api.trial.mockRejectedValueOnce(error)
    await preview()
    await trial()
    expect(page.get('.failure').text()).toContain(hint)
    expect(page.find('.usage').exists()).toBe(false)
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
  })

  it('收到上游截断标记时提示精简样例，不展示残缺内容', async () => {
    api.trial.mockRejectedValueOnce({ code: 422, data: {
      fingerprint: view.fingerprint, reason: 'OUTPUT_LIMIT', output: '残缺内容', outputTokens: 1024, maxTokens: 1024
    } })
    await preview()
    await trial()
    expect(page.get('.failure').text()).toContain('已被截断')
    expect(page.get('.usage').text()).toContain('输出 1024 token')
    expect(page.text()).not.toContain('残缺内容')
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
  })

  it('取消调用不消费模型，编辑样例或回退配置后必须重新确认', async () => {
    await preview()
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
    await trial()
    expect(api.trial).not.toHaveBeenCalled()
    await trial()
    await page.get('.actions input[type=checkbox]').setValue(true)
    await page.get('#agent-trial-input').setValue('新材料')
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    expect(page.text()).not.toContain('模拟试跑答案')
    await trial()
    await button('上一步').trigger('click')
    await page.get('input[placeholder="便于在应用中心识别的名称"]').setValue('修改名称')
    await button('预览配置').trigger('click')
    await flushPromises()
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    expect(api.publish).not.toHaveBeenCalled()
  })

  it('提交期间锁定样例、试跑及重复提交，失败时不向父页面发送成功事件', async () => {
    let reject!: () => void
    api.publish.mockReturnValueOnce(new Promise((_, fail) => { reject = () => fail(new Error()) }))
    await preview()
    await trial()
    await page.get('.actions input[type=checkbox]').setValue(true)
    await button('创建并启用').trigger('click')
    expect(page.get('#agent-trial-input').attributes('disabled')).toBeDefined()
    expect(button('开始试跑').attributes('disabled')).toBeDefined()
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    reject()
    await flushPromises()
    expect(page.text()).toContain('请先查看列表')
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(api.trial).toHaveBeenCalledOnce()
    expect(api.publish).toHaveBeenCalledOnce()
  })

  it('只允许当前模板的技能，换成空白模板不会带入技能或工具', async () => {
    await open()
    await page.findAll('.templates button')[1].trigger('click')
    await button('下一步').trigger('click')
    expect(page.text()).not.toContain('内置技能')
    await button('预览配置').trigger('click')
    await flushPromises()
    expect(api.preview).toHaveBeenCalledWith(expect.objectContaining({ template: 'blank', skillBindings: [] }))
    expect(page.text()).not.toContain('ai:mcp:invoke')
  })

  it('模型不可用、试跑失败或响应指纹不一致时始终不能创建', async () => {
    api.preview.mockResolvedValueOnce({ ...view, issues: ['决策模型不可用'] })
    await preview()
    expect(page.text()).toContain('决策模型不可用')
    expect(button('开始试跑')).toBeUndefined()
    await button('刷新预览').trigger('click')
    await flushPromises()
    api.trial.mockRejectedValueOnce(new Error()).mockResolvedValueOnce({ ...tested, result: { fingerprint: 'other' } })
    await trial()
    expect(button('创建并启用').attributes('disabled')).toBeDefined()
    await trial()
    expect(page.find('.actions input').exists()).toBe(false)
    expect(api.publish).not.toHaveBeenCalled()
  })

  it('换租户后销毁草稿，迟到的试跑回答不能在新租户启用', async () => {
    let respond!: (data: typeof tested) => void
    api.trial.mockReturnValueOnce(new Promise(resolve => { respond = resolve }))
    await preview()
    await trial()
    store.tenantId++
    await flushPromises()
    respond(tested)
    await flushPromises()
    expect(page.find('.wizard').exists()).toBe(false)
    expect(page.text()).not.toContain('模拟试跑答案')
    expect(api.publish).not.toHaveBeenCalled()
  })

  it('多租户只允许具备配置权限的平台账号，缺少试跑权限仅可预览', async () => {
    store.userInfo.permissions = ['ai:agent:query', 'ai:agent:config']
    await preview()
    expect(button('开始试跑')).toBeUndefined()
    store.userInfo.accountType = 1
    await flushPromises()
    expect(wrapper.find('button').exists()).toBe(false)
    await wrapper.setProps({ tenantEnabled: false })
    expect(wrapper.find('button').exists()).toBe(true)
    store.userInfo.permissions = ['ai:agent:query']
    await flushPromises()
    expect(wrapper.find('button').exists()).toBe(false)
  })
})
