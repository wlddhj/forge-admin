import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { reactive, ref } from 'vue'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { McpProfile, McpReceipt } from '@/api/ai/mcp'
import Mcp from '../index.vue'
import CallbackReceipt from '@/views/workflow/instance/components/CallbackReceipt.vue'

const api = vi.hoisted(() => ({ setting: vi.fn(), change: vi.fn(), receipt: vi.fn() }))
const permissions = ['ai:mcp:query', 'ai:mcp:manage', 'ai:mcp:use', 'workflow:instance:query', 'workflow:callback:query']
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions } })
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/api/ai/mcp', () => ({ mcpApi: api }))
vi.mock('@/components/DictValue.vue', () => ({ default: { props: ['value'], template: '<span>{{ value }}</span>' } }))

const profile: McpProfile = {
  enabled: true, active: true, serviceCode: 'ERP', agentAllowed: true, revision: 3,
  options: [{ code: 'ERP', name: '测试接收端', callbackId: '9007199254740997', credentialReady: true }],
  calls: [{ toolCode: 'MCP_CALLBACK_RECEIPT', serviceCode: 'ERP', resultCode: 'TIMEOUT', elapsedMs: 6000, createTime: 1797555030 }],
  perMinute: 6, timeoutSeconds: 6, maxBytes: 65536
}
const global = { plugins: [ElementPlus] }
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
    expect(button('停用')).toBeUndefined()
    expect(api.receipt).not.toHaveBeenCalled()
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
})
