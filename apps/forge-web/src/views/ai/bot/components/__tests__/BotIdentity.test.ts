import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox, type MessageBoxData } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BotIdentity, BotToolOption } from '@/api/ai/botIdentity'
import BotIdentityDrawer from '../BotIdentityDrawer.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), trial: vi.fn(), save: vi.fn(), disable: vi.fn(), allowed: vi.fn()
}))
const store = vi.hoisted(() => ({ tenantId: '7', userInfo: { userId: '71' } }))
vi.mock('@/api/ai/botIdentity', () => ({ botIdentityApi: api }))
vi.mock('@/directives/permission', () => ({ hasPermission: api.allowed }))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))

const tool: BotToolOption = {
  binding: { code: 'mcp_list_issues_0123456789abcdef0123', serviceRevision: 3 },
  toolName: 'list_issues', title: 'Issue 列表', serviceName: 'GitHub Issues', serviceCode: 'GH_ISSUES',
  repository: 'example/test', authenticatedVerification: true
}
const options = [tool,
  { ...tool, binding: { code: 'another_issue', serviceRevision: 1 } },
  { ...tool, binding: { code: 'commit', serviceRevision: 4 }, toolName: 'list_commits', title: '提交记录' },
  { ...tool, binding: { code: 'pr', serviceRevision: 6 }, toolName: 'list_pull_requests', repository: 'other/repo' }
]
const row: BotIdentity = {
  id: '9007199254740999', name: '研发日报', enabled: true, dailyLimit: 3, used: 2,
  revision: 4, invalidCount: 0, bindings: [tool.binding]
}
const confirmed = 'confirm' as MessageBoxData
const shell = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true }
}
let wrapper: VueWrapper
const button = (label: string) => wrapper.findAll('button').find(b => b.text() === label)!
async function open(identity = row, online = true) {
  api.list.mockResolvedValue({ options: online ? options : [], online, list: [identity], total: 1 })
  wrapper = mount(BotIdentityDrawer, { props: { modelValue: true }, global })
  await flushPromises()
}

describe('BOT 服务身份', () => {
  beforeEach(() => {
    Object.values(api).forEach(fn => fn.mockReset())
    api.allowed.mockReturnValue(true)
    store.tenantId = '7'
  })
  afterEach(() => {
    wrapper?.unmount()
    ElMessage.closeAll()
    vi.restoreAllMocks()
  })

  it('默认停用，只能按同一仓库逐项选择不同工具，保存不调用远端', async () => {
    await open()
    await button('新建身份').trigger('click')
    await wrapper.get('input[type="text"]').setValue('  我的日报  ')
    expect(wrapper.get('[role="switch"]').attributes('aria-checked')).toBe('false')
    const checks = wrapper.findAll('.option input')
    await checks[0].setValue(true)
    expect(checks.map(el => (el.element as HTMLInputElement).disabled)).toEqual([false, true, false, true])
    await checks[2].setValue(true)
    await wrapper.get('.el-switch').trigger('click')
    await button('保存身份').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(undefined, {
      name: '我的日报', revision: 0, dailyLimit: 10, enabled: true, bindings: [tool.binding, options[2].binding]
    })
    expect(api.trial).not.toHaveBeenCalled()
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('失效的旧版本不会自动重选，去掉最后一项后需再次显式启用', async () => {
    await open({ ...row, bindings: [{ ...tool.binding, serviceRevision: 2 }], invalidCount: 1 })
    expect(wrapper.text()).toContain('已阻止调用')
    expect(button('验证调用')).toBeUndefined()
    await button('编辑').trigger('click')
    const first = wrapper.get('.option input')
    expect((first.element as HTMLInputElement).checked).toBe(false)
    await first.setValue(true)
    await wrapper.get('.el-switch').trigger('click')
    await first.setValue(false)
    await first.setValue(true)
    await button('保存身份').trigger('click')
    expect(api.save).toHaveBeenCalledWith(row.id, expect.objectContaining({ revision: 4, enabled: false, bindings: [tool.binding] }))
  })

  it('确认时说明真实调用范围和预算，取消不调用，确认一次只提交一次', async () => {
    await open()
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel').mockResolvedValue(confirmed)
    api.trial.mockResolvedValue({ success: true, message: '只读验证成功' })
    await button('验证调用').trigger('click')
    await flushPromises()
    expect(api.trial).not.toHaveBeenCalled()
    expect(confirm.mock.calls[0][0]).toContain('example/test')
    expect(confirm.mock.calls[0][0]).toContain('使用服务令牌')
    expect(confirm.mock.calls[0][0]).toContain('今日剩余 1 次')
    await button('验证调用').trigger('click')
    await flushPromises()
    expect(api.trial).toHaveBeenCalledTimes(1)
    expect(api.trial).toHaveBeenCalledWith(row, tool.binding)
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('超时不自动重发，刷新后额度用完则禁止验证', async () => {
    await open()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    api.trial.mockRejectedValue(new Error('timeout'))
    api.list.mockResolvedValue({ options, online: true, list: [{ ...row, used: 3 }], total: 1 })
    await button('验证调用').trigger('click')
    await flushPromises()
    expect(api.trial).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('已达上限')
    expect(button('验证调用').attributes('disabled')).toBeDefined()
  })

  it('缺少 MCP 试查权限仍可管理，环境关闭时可以紧急停用', async () => {
    api.allowed.mockImplementation(code => code !== 'ai:mcp:debug')
    await open()
    expect(button('验证调用')).toBeUndefined()
    api.list.mockResolvedValue({ online: false, options: [], list: [{ ...row, bindings: [], invalidCount: 1 }], total: 1 })
    await button('刷新').trigger('click')
    await flushPromises()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    await button('停用').trigger('click')
    await flushPromises()
    expect(api.disable).toHaveBeenCalledWith(expect.objectContaining({ id: row.id, revision: 4 }))
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('租户切换后丢弃迟到的确认', async () => {
    await open()
    let done!: () => void
    vi.spyOn(ElMessageBox, 'confirm').mockImplementation(() => new Promise(resolve => {
      done = () => resolve(confirmed)
    }))
    await button('验证调用').trigger('click')
    store.tenantId = '8'
    done()
    await flushPromises()
    expect(api.trial).not.toHaveBeenCalled()
  })
})
