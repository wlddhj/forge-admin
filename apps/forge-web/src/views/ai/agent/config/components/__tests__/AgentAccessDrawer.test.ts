import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentConfig } from '@/api/ai/agent'
import type { AgentKnowledge } from '@/api/ai/agentAccess'
import AgentAccessDrawer from '../AgentAccessDrawer.vue'
import AgentCitations from '../../../run/components/AgentCitations.vue'

const api = vi.hoisted(() => ({
  knowledge: vi.fn(), search: vi.fn(), tools: vi.fn(), updateTools: vi.fn(),
  updateKnowledge: vi.fn(), citation: vi.fn(), hasPermission: vi.fn()
}))
vi.mock('@/api/ai/agentAccess', () => ({ agentAccessApi: api }))
vi.mock('@/api/system', () => ({ getDictDataByType: async () => [
  { dictValue: 'ALWAYS', dictLabel: '每次审批' }, { dictValue: 'FIRST', dictLabel: '首次审批' },
  { dictValue: 'NONE', dictLabel: '免审批' }, { dictValue: 'REQUIRED', dictLabel: '强制审批' }
] }))
vi.mock('@/directives/permission', () => ({ hasPermission: api.hasPermission }))

const row = { id: 11, agentName: '助手', executionMode: 'LEGACY' } as AgentConfig
const doc = { id: '9007199254740997', fileName: '差旅规则.pdf' }
const existing = { revision: 4, documents: [doc], unavailable: 0, toolsEnabled: true }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }, DictValue: true }
}
const open = (mode: 'knowledge' | 'tools') => mount(AgentAccessDrawer, {
  props: { modelValue: true, row, mode }, global
})
const citation = () => mount(AgentCitations, {
  props: { stepId: 33, agentId: 11, items: [{ documentId: 9, field: 'content', start: 11, end: 12 }] }, global
})

describe('Agent 知识与工具授权', () => {
  beforeEach(() => {
    Object.values(api).forEach(fn => fn.mockReset())
    api.knowledge.mockResolvedValue(existing)
    api.search.mockResolvedValue([doc, { id: '5', fileName: '附件.md' }])
    api.tools.mockResolvedValue({
      revision: 5, codes: ['sql_query'],
      candidates: [{ code: 'sql_query', title: '只读 SQL', requiresApproval: true, risk: 'HIGH' }]
    })
    api.hasPermission.mockReturnValue(true)
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('本人文档去重，长编号保持原样，失败保留选择且不修改租户工具', async () => {
    api.updateKnowledge.mockRejectedValueOnce(new Error('冲突'))
    const wrapper = open('knowledge')
    await flushPromises()
    expect(api.tools).not.toHaveBeenCalled()
    expect(wrapper.findAll('button').find(b => b.text() === '已选择')!.attributes('disabled')).toBeDefined()
    await wrapper.findAll('button').find(b => b.text() === '添加')!.trigger('click')
    await wrapper.findAll('button').find(b => b.text() === '保存知识库')!.trigger('click')
    await flushPromises()
    expect(api.updateKnowledge).toHaveBeenCalledWith(11, 4, [doc.id, '5'])
    expect(wrapper.text()).toContain('保存失败')
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    await wrapper.findAll('button').find(b => b.text() === '全部移除')!.trigger('click')
    await wrapper.findAll('button').find(b => b.text() === '保存知识库')!.trigger('click')
    await flushPromises()
    expect(api.updateKnowledge).toHaveBeenLastCalledWith(11, 4, [])
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    expect(api.updateTools).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('切换 Agent 时抛弃迟到的绑定，不应向新 Agent 提交上一行的文档', async () => {
    let finish!: (data: AgentKnowledge) => void
    api.knowledge.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...existing, documents: [], unavailable: 1, toolsEnabled: false })
    api.search.mockResolvedValue([])
    const wrapper = open('knowledge')
    await wrapper.setProps({ row: { ...row, id: 12 } })
    await flushPromises()
    finish(existing)
    await flushPromises()
    expect(wrapper.text()).not.toContain(doc.fileName)
    expect(wrapper.text()).toContain('租户已关闭文档检索')
    await wrapper.findAll('button').find(b => b.text() === '保存知识库')!.trigger('click')
    await flushPromises()
    expect(api.updateKnowledge).toHaveBeenCalledWith(12, 4, [])
    wrapper.unmount()
  })

  it('空白名单需要确认，取消不写入，明确保存后禁止全部工具', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel').mockResolvedValueOnce('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const wrapper = open('tools')
    await flushPromises()
    expect(wrapper.text()).toContain('需审批')
    expect(api.knowledge).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(b => b.text() === '全部关闭')!.trigger('click')
    const save = wrapper.findAll('button').find(b => b.text() === '保存白名单')!
    await save.trigger('click')
    await flushPromises()
    expect(api.updateTools).not.toHaveBeenCalled()
    await save.trigger('click')
    await flushPromises()
    expect(api.updateTools).toHaveBeenCalledWith(11, 5, [])
    expect(api.updateKnowledge).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('工具按来源分组，展开标识不改变授权，勾选后按原始编码保存', async () => {
    const code = 'mcp_issue_read_4e99c1ddc496d6e54299'
    api.tools.mockResolvedValue({
      revision: 8, codes: ['document_search'], approvals: { document_search: 'NONE' },
      candidates: [
        { code, title: 'GITHUB_ISSUES · Issue 详情 · github/github-mcp-server', risk: 'HIGH',
          requiresApproval: true, approvalOptions: ['ALWAYS', 'FIRST'] },
        { code: 'document_search', title: '文档检索', risk: 'RESTRICTED',
          requiresApproval: false, approvalOptions: ['NONE', 'ALWAYS'] }
      ]
    })
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const wrapper = open('tools')
    await flushPromises()
    const save = wrapper.findAll('button').find(b => b.text() === '保存白名单')!
    expect(wrapper.get('section[aria-label="内置工具"] .tool-name').text()).toBe('文档检索')
    const mcp = wrapper.get('section[aria-label="MCP 工具"]')
    expect(mcp.get('.tool-name').text()).toBe('Issue 详情')
    expect(mcp.get('.source').text()).toBe('GITHUB_ISSUES · github/github-mcp-server')
    expect(mcp.find('code').exists()).toBe(false)
    wrapper.getComponent({ name: 'ElSwitch' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    expect(mcp.get('code').text()).toBe(code)
    expect(save.attributes('disabled')).toBeDefined()
    await mcp.get('input[type="checkbox"]').setValue(true)
    await flushPromises()
    expect(wrapper.get('.selection').text()).toContain('2 / 2')
    await save.trigger('click')
    await flushPromises()
    expect(api.updateTools).toHaveBeenCalledWith(11, 8, ['document_search', code],
      { document_search: 'NONE', [code]: 'ALWAYS' })
    wrapper.unmount()
  })

  it('只展示平台允许的策略，修改策略即可保存，禁用的工具不提交策略', async () => {
    api.tools.mockResolvedValue({
      revision: 6, codes: ['sql_query', 'mcp_issue_read'], approvals: { sql_query: 'REQUIRED', mcp_issue_read: 'ALWAYS' },
      candidates: [
        { code: 'sql_query', title: 'SQL 查询', risk: 'HIGH', requiresApproval: true, approvalOptions: ['REQUIRED'] },
        { code: 'mcp_issue_read', title: 'GitHub 详情', risk: 'HIGH', requiresApproval: true, approvalOptions: ['ALWAYS', 'FIRST'] },
        { code: 'document_search', title: '文档检索', risk: 'RESTRICTED', requiresApproval: false, approvalOptions: ['NONE', 'ALWAYS'] }
      ]
    })
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const wrapper = open('tools')
    await flushPromises()
    const save = wrapper.findAll('button').find(b => b.text() === '保存白名单')!
    expect(save.attributes('disabled')).toBeDefined()
    expect(wrapper.get('section[aria-label="MCP 工具"] .tool-name').text()).toBe('GitHub 详情')
    expect(wrapper.findAllComponents({ name: 'ElSelect' })).toHaveLength(1)
    expect(wrapper.findAllComponents({ name: 'ElOption' }).map(item => item.props('label'))).toEqual(['每次审批', '首次审批'])
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'FIRST')
    await flushPromises()
    expect(wrapper.text()).toContain('首次审批仅在同一会话内有效')
    expect(save.attributes('disabled')).toBeUndefined()
    await save.trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('自动发送后续查询参数'), expect.any(String), expect.anything())
    expect(api.updateTools).toHaveBeenCalledWith(11, 6, ['sql_query', 'mcp_issue_read'],
      { sql_query: 'REQUIRED', mcp_issue_read: 'FIRST' })
    wrapper.unmount()
  })

  it('仅当后端开放公开仓库资格时可选择免审批，保存前明确提示跨会话外发', async () => {
    api.tools.mockResolvedValue({
      revision: 7, codes: ['mcp_issue_read'], approvals: { mcp_issue_read: 'ALWAYS' },
      candidates: [{ code: 'mcp_issue_read', title: 'GitHub 详情', risk: 'HIGH', requiresApproval: true,
        approvalOptions: ['ALWAYS', 'FIRST', 'NONE'] }]
    })
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const wrapper = open('tools')
    await flushPromises()
    expect(wrapper.findAllComponents({ name: 'ElOption' }).map(item => item.props('label')))
      .toEqual(['每次审批', '首次审批', '免审批'])
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'NONE')
    await flushPromises()
    expect(wrapper.text()).toContain('公开仓库查询将跳过人工待办')
    await wrapper.findAll('button').find(b => b.text() === '保存白名单')!.trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('新会话也可直接发送查询参数'), expect.any(String), expect.anything())
    expect(api.updateTools).toHaveBeenCalledWith(11, 7, ['mcp_issue_read'], { mcp_issue_read: 'NONE' })
    wrapper.unmount()
  })

  it('点击引用才加载内容，失权后重新核对并移除旧片段', async () => {
    api.citation.mockResolvedValueOnce({ fileName: '资料.md', snippet: '<i>样本</i>', citation: '[D9:content:11-12]' })
      .mockRejectedValueOnce(new Error('失效'))
    const wrapper = citation()
    expect(api.citation).not.toHaveBeenCalled()
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(api.citation).toHaveBeenCalledWith(11, 33, 0)
    expect(wrapper.text()).toContain('<i>样本</i>')
    expect(wrapper.find('i').exists()).toBe(false)
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('样本')
    expect(wrapper.text()).toContain('引用已失效')
    wrapper.unmount()
  })

  it('无文档权限时不提供来源读取入口', () => {
    api.hasPermission.mockImplementation(code => code !== 'ai:document:query')
    const wrapper = citation()
    expect(wrapper.find('button').exists()).toBe(false)
    expect(api.citation).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
