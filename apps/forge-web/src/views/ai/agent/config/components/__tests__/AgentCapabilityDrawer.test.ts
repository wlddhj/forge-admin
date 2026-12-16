import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentConfig } from '@/api/ai/agent'
import type { AgentCapability } from '@/api/ai/agentCapability'
import AgentCapabilityDrawer from '../AgentCapabilityDrawer.vue'
import AgentConfigForm from '../AgentConfigForm.vue'

const { preview, trial, updateConfig, hasPermission } = vi.hoisted(() => ({
  preview: vi.fn(), trial: vi.fn(), updateConfig: vi.fn(), hasPermission: vi.fn()
}))
vi.mock('@/api/ai/agentCapability', () => ({ agentCapabilityApi: { preview, trial } }))
vi.mock('@/api/ai/agent', () => ({ agentApi: { updateConfig } }))
vi.mock('@/api/ai/model', () => ({ modelApi: { list: async () => ({ data: [] }) } }))
vi.mock('@/directives/permission', () => ({ hasPermission }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ tenantId: 7 }) }))

const row = {
  id: 11, agentName: '合同标题', graphKey: 'conversational-assistant', executionMode: 'BUSINESS',
  modelBindings: '{"decision":{"modelId":9,"fastResponse":false}}', maxSteps: 1, toolsPerStep: 1, timeoutSeconds: 6
} as AgentConfig
const budget = { maxSteps: 1, toolsPerStep: 1, timeoutSeconds: 6 }
const view: AgentCapability = {
  revision: 'original', fingerprint: 'preview', agentName: row.agentName, enabled: true, business: true,
  sources: ['contract.draft.title'], resourceType: 'contract', scheduled: false, globalOnly: false,
  approvalRequired: true, budget, ceiling: budget, inherited: false, skillsVisible: true,
  models: [{ node: 'decision', binding: 'ID', modelName: '验收模型', modelType: 'text',
    modelId: 9, fastResponse: false, maxTokens: 1024 }],
  phases: [{ code: 'title', name: '拟定合同标题', timeoutSeconds: 6, maxTokens: 700, protocol: 'AUTO' }],
  documentCount: 0,
  tools: [{ code: 'verify', title: '核验', requiresApproval: false, risk: 'RESTRICTED' }],
  skillCount: 1, skills: [{ ref: 'tenant:check@1', sha256: '12345678900abcdef' }], changes: [], issues: []
}
const frame = {
  template: '<div v-if="modelValue"><header><slot name="header" /></header><slot /><footer><slot name="footer" /></footer></div>',
  props: ['modelValue']
}
const global = { plugins: [ElementPlus], stubs: { ElDialog: frame, ElDrawer: frame, DictValue: true } }
const open = () => mount(AgentCapabilityDrawer, { props: { modelValue: true, row }, global })

describe('Agent 能力配置', () => {
  beforeEach(() => {
    preview.mockReset().mockResolvedValue(view)
    trial.mockReset()
    updateConfig.mockReset().mockResolvedValue({})
    hasPermission.mockReset().mockReturnValue(true)
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('只读查询展示阶段预算和版本指纹，缺少试跑权限时不提供调用入口', async () => {
    hasPermission.mockImplementation(p => p !== 'ai:agent:trial')
    const wrapper = open()
    await flushPromises()
    expect(preview).toHaveBeenCalledWith(11, false, undefined)
    expect(wrapper.text()).toContain('合同标题')
    expect(wrapper.get('.phases .phase strong').text()).toBe('拟定合同标题')
    expect(wrapper.text()).toContain('700 token')
    expect(wrapper.text()).toContain('tenant:check@1')
    expect(wrapper.text()).toContain('12345678900a')
    expect(wrapper.text()).not.toContain('只读试跑')
    expect(trial).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('试跑需确认，按已核对的阶段和指纹调用，结果按文本渲染', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel')
      .mockResolvedValueOnce('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    trial.mockResolvedValue({ fingerprint: 'preview', output: '<b>模拟回复</b>', durationMs: 240,
      inputTokens: 250, outputTokens: 16, truncated: true })
    const wrapper = open()
    await flushPromises()
    await wrapper.get('#tab-trial').trigger('click')
    await flushPromises()
    expect(wrapper.get('.trial-panel').isVisible()).toBe(true)
    expect(wrapper.get('.decision').text()).toContain('验收模型')
    expect(wrapper.get('.trial-panel .phase .el-select').text()).toContain('拟定合同标题')
    expect(wrapper.get('.limits').text()).toContain('最长 6 秒')
    expect(wrapper.get('.limits').text()).toContain('输出上限 512 token')
    expect(wrapper.get('.run button').attributes('disabled')).toBeDefined()
    await wrapper.find('textarea').setValue('虚构信息')
    await wrapper.get('.run button').trigger('click')
    await flushPromises()
    expect(trial).not.toHaveBeenCalled()
    await wrapper.get('.run button').trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledTimes(2)
    expect(trial).toHaveBeenCalledWith(11, false, {
      draft: undefined, input: '虚构信息', phase: 'title', fingerprint: 'preview'
    })
    expect(wrapper.get('pre').text()).toBe('<b>模拟回复</b>')
    expect(wrapper.find('pre b').exists()).toBe(false)
    expect(wrapper.get('.answer').text()).toContain('240 毫秒')
    expect(wrapper.get('.usage').text()).toContain('输入 250 token')
    expect(wrapper.get('.usage').text()).toContain('输出 16 token')
    expect(wrapper.get('.usage').text()).toContain('已截断')
    await wrapper.find('textarea').setValue('另一项任务')
    expect(wrapper.find('pre').exists()).toBe(false)
    expect(updateConfig).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('试跑中锁定样例，失败后显示告警，修改样例后恢复空状态', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    let reject!: (error: Error) => void
    trial.mockReturnValueOnce(new Promise((_, fail) => { reject = fail }))
    const wrapper = open()
    await flushPromises()
    await wrapper.get('#tab-trial').trigger('click')
    await wrapper.get('.sample-label button').trigger('click')
    await wrapper.get('.run button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.answer').text()).toContain('等待模型回答')
    expect(wrapper.get('textarea').attributes('disabled')).toBeDefined()
    reject(new Error('试跑失败'))
    await flushPromises()
    expect(wrapper.get('.answer [role="alert"]').text()).toContain('试跑未完成')
    expect(wrapper.get('textarea').attributes('disabled')).toBeUndefined()
    await wrapper.get('textarea').setValue('新任务')
    expect(wrapper.find('.answer [role="alert"]').exists()).toBe(false)
    expect(wrapper.get('.answer').text()).toContain('试跑后将在这里显示回答')
    wrapper.unmount()
  })

  it('切换对话到定时任务时清空样例，更新来源并明确显示空工具范围', async () => {
    const chat = { ...view, business: false, sources: ['CONVERSATION', 'SCHEDULED'], phases: [], resourceType: null }
    preview.mockResolvedValueOnce(chat).mockResolvedValueOnce({ ...chat, scheduled: true, tools: [] })
    const wrapper = mount(AgentCapabilityDrawer, {
      props: { modelValue: true, row: { ...row, executionMode: 'LEGACY' } }, global
    })
    await flushPromises()
    expect(wrapper.get('.sources .current').text()).toBe('用户对话')
    await wrapper.get('#tab-trial').trigger('click')
    await wrapper.get('textarea').setValue('虚构信息')
    await wrapper.findAll('.entry input')[1].setValue()
    await flushPromises()
    expect(preview).toHaveBeenLastCalledWith(11, true, undefined)
    expect(wrapper.get('.sources .current').text()).toBe('定时任务')
    expect(wrapper.get('.overview').text()).toContain('当前入口暂无可用工具')
    expect(wrapper.get('textarea').element.value).toBe('')
    expect(trial).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('旧行的慢响应不能覆盖新行，存在阻断原因时禁用试跑', async () => {
    let finish!: (data: AgentCapability) => void
    preview.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...view, agentName: '流程排查', issues: ['技能已撤销'],
        phases: [{ code: 'diagnosis', name: '排查回调异常', timeoutSeconds: 35, maxTokens: 1600, protocol: 'JSON' }] })
    const wrapper = open()
    await wrapper.setProps({ row: { ...row, id: 12 } })
    finish(view)
    await flushPromises()
    expect(wrapper.text()).toContain('流程排查')
    expect(wrapper.get('.phases .phase strong').text()).toBe('排查回调异常')
    expect(wrapper.text()).not.toContain('合同标题')
    expect(wrapper.text()).toContain('技能已撤销')
    expect(wrapper.get('.run button').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('编辑只在核对差异后提交同一份草稿及其基准，未改模型时保留节点设置', async () => {
    preview.mockResolvedValueOnce(view).mockResolvedValueOnce({
      ...view, agentName: '标题复核', changes: [{ field: '名称', before: '合同标题', after: '标题复核' }]
    })
    const wrapper = mount(AgentConfigForm, { global })
    wrapper.vm.open(row)
    await flushPromises()
    await wrapper.get('input').setValue('标题复核')
    await wrapper.findAll('button').find(btn => btn.text() === '预览变更')!.trigger('click')
    await flushPromises()
    expect(updateConfig).not.toHaveBeenCalled()
    expect(wrapper.get('.change').text()).toContain('标题复核')
    const patch = preview.mock.calls[1][2]
    expect(patch.agentName).toBe('标题复核')
    expect(JSON.parse(patch.modelBindings).decision).toEqual({ modelId: 9, fastResponse: false })
    await wrapper.findAll('button').find(btn => btn.text() === '确认保存')!.trigger('click')
    await flushPromises()
    expect(updateConfig).toHaveBeenCalledWith(11, patch, 'original')
    expect(wrapper.emitted('success')).toHaveLength(1)
    wrapper.unmount()
  })
})
