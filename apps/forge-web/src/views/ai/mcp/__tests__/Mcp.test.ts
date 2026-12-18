import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { reactive, ref } from 'vue'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { VxeColumn, VxeTable, VxeToolbar } from 'vxe-table'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { McpProfile, McpReceipt, McpService } from '@/api/ai/mcp'
import Mcp from '../index.vue'
import CallbackReceipt from '@/views/workflow/instance/components/CallbackReceipt.vue'

const api = vi.hoisted(() => ({ setting: vi.fn(), change: vi.fn(), receipt: vi.fn(), directory: vi.fn(), save: vi.fn(),
  trial: vi.fn(), grant: vi.fn(), remove: vi.fn(), probe: vi.fn(), report: vi.fn(), demoTools: vi.fn(), demo: vi.fn() }))
const permissions = ['ai:mcp:query', 'ai:mcp:manage', 'ai:mcp:use', 'workflow:instance:query', 'workflow:callback:query']
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions } })
vi.mock('@/api/system', () => ({
  getDictDataByType: async () => [{ dictValue: 'MCP_CALLBACK_RECEIPT', dictLabel: '流程回调处理回执' }]
}))
vi.mock('@/api/workflow/callback', () => ({ callbackApi: { page: vi.fn() } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/api/ai/mcp', () => ({ mcpApi: api }))
vi.mock('@/components/DictValue.vue', () => ({ default: { props: ['value'], template: '<span>{{ value }}</span>' } }))

const profile: McpProfile = {
  enabled: true, active: true, serviceCode: 'ERP', agentAllowed: true, revision: 3,
  options: [{ code: 'ERP', name: '测试接收端', callbackId: '9007199254740997', credentialReady: true }],
  calls: [{ toolCode: 'MCP_CALLBACK_RECEIPT', serviceCode: 'ERP', resultCode: 'TIMEOUT',
    timeoutDetail: '工具发现阶段超时（整轮限时 6 秒）', elapsedMs: 6000, createTime: 1797555030 }],
  perMinute: 6, timeoutSeconds: 6, maxBytes: 65536
}
const global = { plugins: [ElementPlus], components: { VxeColumn, VxeTable, VxeToolbar } }
const dialogs = { ...global, stubs: { teleport: true } }
const registered: McpService = {
  id: '9007199254740997', code: 'SUPPLY', name: '库存系统', endpoint: 'https://stock.example.com/mcp',
  callbackId: null, revision: 3, checkedAt: 1797555030, timeoutSeconds: null, effectiveTimeoutSeconds: 6,
  tools: [{ name: 'inventory_alert_summary', title: '库存预警', reason: null },
    { name: 'update_order', title: '其他工具', reason: '存在写入风险' }],
  grants: ['inventory_alert_summary']
}

const github: McpService = {
  ...registered, code: 'GITHUB_ISSUES', name: 'GitHub Issues', endpoint: null, effectiveTimeoutSeconds: 20, grants: ['issue_read'],
  tools: [{ name: 'issue_read', title: 'Issue 详情', reason: null, form: {
    github: true, repository: 'octocat/Hello-World', agentCode: 'mcp_issue_read_sample',
    schema: { required: ['issue_number'], properties: {
      issue_number: { type: 'integer', minimum: 1 }, perPage: { type: 'integer', default: 5, maximum: 20 },
      state: { type: 'string', enum: ['OPEN', 'CLOSED'] }, labels: { type: 'array', items: { type: 'string' } }
    } }
  } }]
}

async function online(row: McpService = registered) {
  user.userInfo.permissions = [...permissions, 'ai:mcp:register', 'ai:mcp:report']
  api.directory.mockResolvedValue({ onlineAllowed: true, services: [row] })
  wrapper = mount(Mcp, { global: dialogs })
  await flushPromises()
}
const props = { instanceId: '9007199254740998', recordId: '9007199254740999' }
const confirmed = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>
let wrapper: VueWrapper
const button = (name: string) => wrapper.findAll('button').find(item => item.text() === name)!

describe('租户 MCP 接入和流程回执', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    user.tenantId = 7
    user.userInfo = { userId: 71, permissions }
    api.setting.mockResolvedValue(profile)
    api.directory.mockResolvedValue({ onlineAllowed: false, services: [] })
  })
  afterEach(() => {
    wrapper?.unmount()
    ElMessage.closeAll()
    vi.restoreAllMocks()
  })

  it('只读角色只看本租户的登记与审计，没有管理按钮或外部调用', async () => {
    user.userInfo.permissions = ['ai:mcp:query']
    wrapper = mount(Mcp, { global })
    await flushPromises()
    expect(wrapper.text()).toContain('测试接收端 · 回调 #9007199254740997')
    expect(wrapper.text()).toContain('TIMEOUT')
    expect(wrapper.text()).toContain('工具发现阶段超时（整轮限时 6 秒）')
    expect(wrapper.text()).toContain('6000 ms')
    expect(wrapper.get('[title="MCP_CALLBACK_RECEIPT"]').text()).toBe('流程回调处理回执')
    expect(button('停用')).toBeUndefined()
    expect(api.receipt).not.toHaveBeenCalled()
  })

  it('最近调用按服务和结果交叉筛选，保留历史编码、零耗时和未知耗时，筛选不调用外部服务', async () => {
    const call = profile.calls[0]
    api.setting.mockResolvedValue({ ...profile, calls: [
      { ...call, serviceCode: github.code, remoteTool: 'list_issues', elapsedMs: 0, resultCode: 'SUCCESS', timeoutDetail: null },
      { ...call, serviceCode: null, elapsedMs: null, resultCode: 'PENDING', timeoutDetail: null },
      call
    ] })
    api.directory.mockResolvedValue({ onlineAllowed: true, services: [github] })
    wrapper = mount(Mcp, { global })
    await flushPromises()
    const recent = wrapper.get('.mcp-calls')
    expect(recent.text()).toContain('GitHub Issues')
    expect(recent.text()).toContain('未登记服务')
    expect(recent.text()).toContain('ERP')
    expect(recent.findAll('.duration').map(item => item.text())).toEqual(['0 ms', '—', '6000 ms'])
    const [service, result] = recent.findAllComponents({ name: 'ElSelect' })
    result.vm.$emit('update:modelValue', 'TIMEOUT')
    await flushPromises()
    expect(recent.findAll('.duration')).toHaveLength(1)
    expect(recent.text()).not.toContain('未登记服务')
    service.vm.$emit('update:modelValue', github.code)
    await flushPromises()
    expect(recent.text()).toContain('没有符合筛选条件的调用')
    service.vm.$emit('update:modelValue', undefined)
    await flushPromises()
    expect(recent.get('.duration').text()).toBe('6000 ms')
    expect(recent.text()).toContain('工具发现阶段超时')
    expect(api.setting).toHaveBeenCalledTimes(1)
    expect(api.probe).not.toHaveBeenCalled()
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('全局关闭后仍可明确确认停用，不用旧版本覆盖新登记', async () => {
    api.setting.mockResolvedValue({ ...profile, enabled: false, active: false, options: [] })
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel').mockResolvedValue(confirmed)
    wrapper = mount(Mcp, { global })
    await flushPromises()
    expect(wrapper.text()).toContain('部署环境尚未开启 MCP')
    await button('停用').trigger('click')
    await flushPromises()
    expect(api.change).not.toHaveBeenCalled()
    await button('停用').trigger('click')
    await flushPromises()
    expect(api.change).toHaveBeenCalledWith(null, 3)
  })

  it('重新绑定必须确认，租户切换时取消旧确认', async () => {
    api.setting.mockResolvedValue({ ...profile, active: false })
    let confirm!: () => void
    vi.spyOn(ElMessageBox, 'confirm').mockImplementation(() => new Promise(resolve => { confirm = () => resolve(confirmed) }))
    wrapper = mount(Mcp, { global })
    await flushPromises()
    await button('启用服务').trigger('click')
    user.tenantId = 0
    confirm()
    await flushPromises()
    expect(api.change).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('测试接收端')
    expect(wrapper.text()).toContain('切换到具体租户')
  })

  it('回执必须手动查询，长编号保持原值，撤权后不再显示', async () => {
    api.receipt.mockResolvedValue({ available: true, message: '接收方报告已处理' })
    wrapper = mount(CallbackReceipt, { props, global })
    expect(api.receipt).not.toHaveBeenCalled()
    await button('查询接收方回执').trigger('click')
    await flushPromises()
    expect(api.receipt).toHaveBeenCalledWith(props.instanceId, props.recordId, expect.any(AbortSignal))
    expect(wrapper.text()).toContain('仅供参考')
    user.userInfo.permissions = ['ai:mcp:use']
    await flushPromises()
    expect(wrapper.text()).toBe('')
  })

  it('切换投递后丢弃迟到的回执，网络异常只提示缺少证据', async () => {
    let finish!: (reply: McpReceipt) => void
    api.receipt.mockImplementationOnce(() => new Promise(resolve => { finish = resolve })).mockRejectedValueOnce(new Error())
    wrapper = mount(CallbackReceipt, { props, global })
    await button('查询接收方回执').trigger('click')
    await wrapper.setProps({ recordId: '42' })
    expect(api.receipt.mock.calls[0][2].aborted).toBe(true)
    finish({ available: true, message: '旧回执' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('旧回执')
    await button('查询接收方回执').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('本地投递结果不变')
  })

  it('即使没有开启外部连接，也能发现并试用内置示例', async () => {
    api.demoTools.mockResolvedValue(registered.tools)
    api.demo.mockResolvedValue({ success: true, message: '低库存商品 12 种' })
    user.userInfo.permissions = ['ai:mcp:query']
    wrapper = mount(Mcp, { global: dialogs })
    await flushPromises()
    expect(button('新增服务')).toBeUndefined()
    await button('内置演示').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('存在写入风险')
    expect(wrapper.findAll('button').filter(item => item.text() === '试查')).toHaveLength(1)
    await button('试查').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('低库存商品 12 种')
    expect(api.report).not.toHaveBeenCalled()
    expect(api.probe).not.toHaveBeenCalled()
  })

  it('测试连接只发送登记版本，成功后刷新新工具及审计', async () => {
    await online()
    api.probe.mockResolvedValue({ success: true, message: '发现 2 个工具' })
    api.directory.mockResolvedValue({ onlineAllowed: true, services: [{ ...registered, revision: 4 }] })
    await button('测试连接').trigger('click')
    await flushPromises()
    expect(api.probe).toHaveBeenCalledWith(registered, expect.any(AbortSignal))
    expect(api.report).not.toHaveBeenCalled()
    expect(api.setting).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('发现 2 个工具')
  })

  it('GitHub 动态工具授权须绑定仓库，管理权限不包含试查', async () => {
    const service = { ...github, grants: [], tools: [{ ...github.tools[0],
      form: { ...github.tools[0].form!, repository: null, agentCode: null } }] }
    api.directory.mockResolvedValue({ onlineAllowed: true, services: [service] })
    wrapper = mount(Mcp, { global: dialogs })
    await flushPromises()
    expect(button('试查工具')).toBeUndefined()
    await button('工具授权').trigger('click')
    await flushPromises()
    await wrapper.get('input[type=checkbox]').setValue(true)
    expect(button('保存授权').attributes('disabled')).toBeDefined()
    await wrapper.get('input#mcp-repository').setValue('octocat/Hello-World')
    await button('保存授权').trigger('click')
    await flushPromises()
    expect(api.grant).toHaveBeenCalledWith(service, ['issue_read'], 'octocat/Hello-World')
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('回显示例仓库时提醒核对，换仓只保存明确填写的仓库并提示重新绑定', async () => {
    const service = { ...github, tools: [{ ...github.tools[0], form: { ...github.tools[0].form!, repository: 'owner/repo' } }] }
    api.directory.mockResolvedValue({ onlineAllowed: true, services: [service] })
    const success = vi.spyOn(ElMessage, 'success')
    wrapper = mount(Mcp, { global: dialogs })
    await flushPromises()
    await button('工具授权').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('owner/repo 是格式示例')
    expect(button('保存授权').attributes('disabled')).toBeDefined()
    expect(api.grant).not.toHaveBeenCalled()
    await wrapper.get('input#mcp-repository').setValue('github/github-mcp-server')
    expect(wrapper.text()).not.toContain('owner/repo 是格式示例')
    expect(wrapper.text()).toContain('旧仓库的工具绑定将失效')
    await button('保存授权').trigger('click')
    await flushPromises()
    expect(api.grant).toHaveBeenCalledWith(service, ['issue_read'], 'github/github-mcp-server')
    expect(success).toHaveBeenCalledWith(expect.stringContaining('智能体管理 → 白名单'))
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('试查使用授权版本与表单参数，省略空字段，结果按纯文本展示且切换租户即清除', async () => {
    user.userInfo.permissions = ['ai:mcp:query', 'ai:mcp:debug']
    api.directory.mockResolvedValue({ onlineAllowed: true, services: [github] })
    api.trial.mockResolvedValue({ success: true, message: '<b>测试 Issue</b>' })
    api.setting.mockResolvedValue({ ...profile, calls: [{ ...profile.calls[0], toolCode: 'MCP_TRIAL', remoteTool: 'issue_read' }] })
    wrapper = mount(Mcp, { global })
    await flushPromises()
    expect(wrapper.get('[title="MCP_TRIAL"]').text()).toContain('MCP_TRIAL')
    expect(wrapper.get('.mcp-calls').text()).toContain('issue_read')
    await button('试查工具').trigger('click')
    await flushPromises()
    expect(document.body.textContent).toContain('octocat/Hello-World')
    const submit = () => Array.from(document.body.querySelectorAll('button')).find(el => el.textContent?.trim() === '开始试查')!
    expect(submit().disabled).toBe(true)
    const input = wrapper.findAllComponents({ name: 'ElInputNumber' })[0]
    input.vm.$emit('update:modelValue', 42)
    await flushPromises()
    submit().click()
    await flushPromises()
    expect(api.trial).toHaveBeenCalledWith(github, 'issue_read', { issue_number: 42, perPage: 5 }, expect.any(AbortSignal))
    expect(document.body.querySelector('pre')?.textContent).toBe('<b>测试 Issue</b>')
    expect(document.body.querySelector('pre b')).toBeNull()
    user.tenantId = 8
    await flushPromises()
    expect(document.body.textContent).not.toContain('测试 Issue')
    expect(api.trial.mock.calls[0][3].aborted).toBe(true)
  })

  it('声明不支持的工具不可选，撤销授权提交空清单及已读版本', async () => {
    await online()
    await button('工具授权').trigger('click')
    await flushPromises()
    const boxes = wrapper.findAll('input[type=checkbox]')
    expect(boxes).toHaveLength(2)
    expect(boxes[1].attributes('disabled')).toBeDefined()
    await boxes[0].setValue(false)
    await button('撤销全部授权').trigger('click')
    await flushPromises()
    expect(api.grant).toHaveBeenCalledWith(registered, [])
  })

  it('单独调整超时时沿用授权和凭据，提交时携带已读版本', async () => {
    await online()
    expect(wrapper.text()).toContain('整轮超时 6 秒（默认）')
    await button('编辑').trigger('click')
    await flushPromises()
    const timeout = wrapper.get('input[placeholder="默认 6 秒"]')
    await timeout.setValue('40')
    await timeout.trigger('change')
    await flushPromises()
    expect(wrapper.text()).toContain('保留测试结果、工具授权、仓库和回执绑定')
    expect(button('保存并重置授权')).toBeUndefined()
    await button('保存超时设置').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(registered.id, expect.objectContaining({
      timeoutSeconds: 40, token: undefined, endpoint: registered.endpoint, revision: 3
    }))
  })

  it('恢复默认清除自定义值，GitHub 地址提示 20 秒', async () => {
    await online({ ...github, endpoint: 'https://api.githubcopilot.com/mcp/x/issues/readonly',
      timeoutSeconds: 45, effectiveTimeoutSeconds: 45 })
    expect(wrapper.text()).toContain('整轮超时 45 秒')
    await button('编辑').trigger('click')
    await flushPromises()
    await button('恢复默认').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('留空默认 20 秒')
    await button('保存超时设置').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(github.id, expect.objectContaining({ timeoutSeconds: null, revision: 3 }))
  })

  it('编辑不回显令牌，变更地址后不允许继续使用原凭据', async () => {
    await online()
    await button('编辑').trigger('click')
    await flushPromises()
    const password = wrapper.get('input[type=password]')
    expect((password.element as HTMLInputElement).value).toBe('')
    await wrapper.get('input[placeholder="https://orders.example.com/mcp"]').setValue('https://new.example.com/mcp')
    await button('保存并重置授权').trigger('click')
    await flushPromises()
    expect(api.save).not.toHaveBeenCalled()
    await password.setValue('local-test-token')
    await button('保存并重置授权').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(registered.id, expect.objectContaining({
      endpoint: 'https://new.example.com/mcp', token: 'local-test-token', revision: 3
    }))
  })

  it('切换租户时取消尚未完成的汇总查询', async () => {
    await online()
    let done!: (value: { success: boolean; message: string }) => void
    api.report.mockImplementation(() => new Promise(resolve => { done = resolve }))
    await button('查询库存预警').trigger('click')
    user.tenantId = 0
    await flushPromises()
    expect(api.report.mock.calls[0][2].aborted).toBe(true)
    done({ success: true, message: '原租户汇总' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('原租户汇总')
  })

  it('取消删除时不提交，确认后只删除选中版本', async () => {
    await online()
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel').mockResolvedValue(confirmed)
    await button('删除').trigger('click')
    await flushPromises()
    expect(api.remove).not.toHaveBeenCalled()
    await button('删除').trigger('click')
    await flushPromises()
    expect(api.remove).toHaveBeenCalledWith(registered)
  })
})
