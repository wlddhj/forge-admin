import { flushPromises, mount } from '@vue/test-utils'
import { reactive, ref } from 'vue'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { McpCallDetail } from '@/api/ai/mcp'
import TablePagination from '@/components/TablePagination.vue'
import McpHistoryDrawer from '../components/McpHistoryDrawer.vue'
import McpTraceDrawer from '../components/McpTraceDrawer.vue'

const api = vi.hoisted(() => ({ calls: vi.fn(), call: vi.fn() }))
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: ['ai:mcp:query', 'ai:agent:query'] } })
vi.mock('@/api/ai/mcp', () => ({ mcpApi: api }))
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/api/system', () => ({ getDictDataByType: async () => [] }))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(true) }) }))
const global = {
  plugins: [ElementPlus],
  stubs: {
    ElDrawer: { template: '<section><slot /><slot name="footer" /></section>' },
    VxeToolbar: true, VxeColumn: true, VxeTable: true,
    ElDatePicker: true, DictValue: { props: ['value'], template: '<span>{{ value }}</span>' }
  }
}
const runId = '9007199254740998'
const record = { id: '9007199254740997', toolCode: 'MCP_AGENT', remoteTool: 'list_issues', serviceCode: 'GITHUB',
  createTime: 1797555030, resultCode: 'DENIED', elapsedMs: 0 }
const trace: McpCallDetail = {
  call: record, runId, agentName: '研发助手', repository: 'github/github-mcp-server', toolTitle: 'Issue 列表',
  approvalMode: 'NONE', authenticated: false, attempted: true, responded: true,
  steps: [{ title: '返回后权限复核', elapsedMs: 0 }], advice: '返回后复核失败，结果已丢弃。'
}

describe('MCP 调用历史与诊断', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    user.tenantId = 7
    api.calls.mockResolvedValue({ list: [record], total: 45 })
    api.call.mockResolvedValue(trace)
  })

  it('翻页、筛选和重置始终保留运行条件，运行内诊断不循环打开自身', async () => {
    const wrapper = mount(McpHistoryDrawer, { props: { modelValue: true, runId }, global })
    await flushPromises()
    const pager = wrapper.getComponent(TablePagination)
    pager.vm.$emit('update:pageNum', 2)
    pager.vm.$emit('change')
    await flushPromises()
    expect(api.calls.mock.lastCall?.[0]).toMatchObject({ pageNum: 2, pageSize: 20, runId })
    const fields = wrapper.findAllComponents({ name: 'ElSelect' })
    fields[0].vm.$emit('update:modelValue', 'github')
    fields[1].vm.$emit('update:modelValue', 'list_issues')
    fields[2].vm.$emit('update:modelValue', 'DENIED')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.calls.mock.lastCall?.[0]).toMatchObject({ pageNum: 1, runId, serviceCode: 'GITHUB', tool: 'list_issues', resultCode: 'DENIED' })
    await wrapper.findAll('button').find(b => b.text() === '重置')!.trigger('click')
    await flushPromises()
    expect(api.calls.mock.lastCall?.[0]).toMatchObject({ pageNum: 1, runId, serviceCode: undefined, tool: undefined, resultCode: undefined })
    await wrapper.get('article button').trigger('click')
    await flushPromises()
    expect(api.call.mock.lastCall?.[0]).toBe(record.id)
    expect(wrapper.text()).toContain('返回后复核失败，结果已丢弃')
    expect(wrapper.text()).toContain('已收到远端响应')
    expect(wrapper.text()).toContain('github/github-mcp-server')
    expect(wrapper.text()).toContain('研发助手')
    expect(wrapper.text()).toContain('匿名核验')
    expect(wrapper.text()).toContain('0 ms')
    expect(wrapper.findAll('button').some(b => b.text() === '运行 #' + runId)).toBe(false)
    wrapper.unmount()
  })

  it('BOT 历史保留大整数身份编号，诊断按当时授权版本展示且不关联个人运行', async () => {
    const bot = { ...record, toolCode: 'MCP_BOT', botIdentityId: '9007199254740999', botRevision: 3, botExecutionId: '9007199254740981' }
    api.calls.mockResolvedValue({ list: [bot], total: 1 })
    api.call.mockResolvedValue({ call: bot, steps: [], authenticated: true, attempted: false })
    const wrapper = mount(McpHistoryDrawer, { props: { modelValue: true }, global })
    await flushPromises()
    expect(wrapper.text()).toContain('#9007199254740999')
    await wrapper.get('article button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('BOT #9007199254740999 · 授权版本 3')
    expect(wrapper.text()).toContain('巡检尝试#9007199254740981')
    expect(wrapper.text()).not.toContain('关联运行')
    wrapper.unmount()
  })

  it('跨租户时终止旧请求，迟到的记录无法重新展示', async () => {
    let finish!: (value: unknown) => void
    api.calls.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mount(McpHistoryDrawer, { props: { modelValue: true }, global })
    const signal = api.calls.mock.lastCall?.[1] as AbortSignal
    user.tenantId = 8
    finish({ list: [record], total: 1 })
    await flushPromises()
    expect(signal.aborted).toBe(true)
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    expect(wrapper.text()).not.toContain('GITHUB')
    wrapper.unmount()
  })

  it('仅可见关联才允许打开运行，未知、未发起与发送未确认三种情况分开说明', async () => {
    const wrapper = mount(McpTraceDrawer, { props: { modelValue: true, callId: record.id }, global })
    await flushPromises()
    await wrapper.get('dd button').trigger('click')
    expect(wrapper.emitted('run')).toEqual([[runId]])
    api.call.mockResolvedValueOnce({ call: record, steps: [] })
    await wrapper.setProps({ callId: '2' })
    await flushPromises()
    expect(wrapper.text()).toContain('无法确认是否发起')
    expect(wrapper.text()).toContain('暂无追踪数据')
    expect(wrapper.text()).not.toContain('github/github-mcp-server')
    expect(wrapper.text()).not.toContain(runId)
    api.call.mockResolvedValueOnce({ ...trace, attempted: false, responded: false })
    await wrapper.setProps({ callId: '3' })
    await flushPromises()
    expect(wrapper.text()).toContain('未发起工具查询')
    api.call.mockResolvedValueOnce({ ...trace, responded: false })
    await wrapper.setProps({ callId: '4' })
    await flushPromises()
    expect(wrapper.text()).toContain('未确认远端是否收到')
    wrapper.unmount()
  })

  it('刷新待确认记录和切换诊断时只保留最后一次响应', async () => {
    api.call.mockResolvedValueOnce({ call: { ...record, resultCode: 'PENDING' }, steps: [] })
    let finish!: (value: unknown) => void
    api.call.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mount(McpTraceDrawer, { props: { modelValue: true, callId: record.id }, global })
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '刷新状态')!.trigger('click')
    const signal = api.call.mock.lastCall?.[1] as AbortSignal
    api.call.mockRejectedValueOnce(new Error('denied'))
    await wrapper.setProps({ callId: '9' })
    finish(trace)
    await flushPromises()
    expect(signal.aborted).toBe(true)
    expect(wrapper.text()).not.toContain(runId)
    expect(wrapper.text()).toContain('无法读取调用记录')
    wrapper.unmount()
  })
})
