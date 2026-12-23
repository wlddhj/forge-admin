import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { reactive, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Assistant from '../index.vue'
import { takeStart } from '../start'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const api = vi.hoisted(() => ({
  setting: vi.fn(), reset: vi.fn(), change: vi.fn(), list: vi.fn(), tasks: vi.fn(),
  toggle: vi.fn(), preferences: vi.fn(), methods: vi.fn()
}))
const permissions = ['ai:assistant:query', 'ai:application:query', 'ai:task-center:query', 'ai:agent:query',
  'ai:chat:list', 'ai:chat:create', 'ai:chat:query', 'ai:experience:submit', 'ai:memory:use']
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions } })
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/api/ai/assistant', () => ({ assistantApi: api }))
vi.mock('@/api/ai/application', () => ({ applicationApi: { list: api.list } }))
vi.mock('@/api/ai/memory', () => ({ memoryApi: { list: api.preferences, toggle: api.toggle } }))
vi.mock('@/api/ai/experiencePlus', () => ({ methodApi: { page: api.methods } }))
vi.mock('@/api/ai/taskCenter', () => ({ taskCenterApi: { list: api.tasks } }))
vi.mock('../../task-center/components/TaskDetailDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../task-center/components/BotDraftDialog.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../agent/run/components/RunDetailDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../chat/components/MemoryDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../chat/components/PersonalMethodDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('@/components/DictValue.vue', () => ({ default: { template: '<span />' } }))

const confirmed = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>
const profile = {
  targetKey: 'team:8', unavailable: false, revision: 3, methodEpoch: 2,
  targets: [{ key: 'team:8', name: '团队目标' }], memory: { enabled: true, revision: 9 }
}
let wrapper: VueWrapper
async function enter() {
  const routes = ['/ai/assistant', '/ai/chat', '/ai/task-center', '/ai/application']
    .map(path => ({ path, component: { template: '<div />' } }))
  const router = createRouter({ history: createMemoryHistory(), routes })
  await router.push('/ai/assistant')
  wrapper = mount(Assistant, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return router
}
const button = (name: string) => wrapper.findAll('button').find(b => b.text() === name)!

describe('个人助手', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    user.tenantId = 7
    user.userInfo = { userId: 71, permissions }
    api.setting.mockResolvedValue(profile)
    api.tasks.mockImplementation(async query => ({ total: 1, records: [{
      title: query.view === 'PENDING' ? '待我审批' : '我的巡检', source: 'TASK', recordId: 11, createdAt: 1700000000
    }] }))
    api.list.mockResolvedValue({
      entries: [{ key: 'team:8', name: '常用助手' }, { key: 'bot:mine', name: '无菜单' }],
      favorites: ['team:8', 'bot:mine'], recent: ['team:8', 'agent:19']
    })
    api.preferences.mockResolvedValue({ list: [{ id: 1, content: '先给结论' }] })
    api.methods.mockResolvedValue({ list: [{ id: '9007199254740995', title: '比对方法' }] })
  })
  afterEach(() => {
    wrapper?.unmount()
    ElMessage.closeAll()
    vi.restoreAllMocks()
  })

  it('分别使用本人和待审批视图，跳转只带一次性标记', async () => {
    const router = await enter()
    expect(api.tasks.mock.calls.map(c => c[0].view).sort()).toEqual(['MINE', 'PENDING'])
    expect(wrapper.text()).toContain('待我审批')
    expect(wrapper.text()).toContain('我的巡检')
    expect(wrapper.findAll('.tile')).toHaveLength(1)
    expect(wrapper.text()).toContain('先给结论')
    await button('仅本轮使用').trigger('click')
    await flushPromises()
    const route = router.currentRoute.value
    expect(route.path).toBe('/ai/chat')
    expect(route.fullPath).not.toContain('9007199254740995')
    expect(takeStart(route.query.aiAssistant, '7/71')?.method).toEqual({ methodId: '9007199254740995', methodEpoch: 2 })
    expect(takeStart(route.query.aiAssistant, '7/71')).toBeUndefined()
  })

  it('仅有助手权限时不请求来源数据，失效目标可清除且不静默回退', async () => {
    user.userInfo.permissions = ['ai:assistant:query']
    api.setting.mockResolvedValue({ ...profile, unavailable: true, targetKey: null, memory: null, targets: [] })
    await enter()
    for (const call of [api.tasks, api.list, api.methods, api.preferences]) expect(call).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('原目标已停用')
    await button('恢复系统默认').trigger('click')
    expect(api.change).toHaveBeenCalledWith(null, 3)
  })

  it('召回开关与重置分别提交已读版本，只有重置才影响默认目标', async () => {
    await enter()
    await wrapper.get('.el-switch').trigger('click')
    await flushPromises()
    expect(api.toggle).toHaveBeenCalledWith({ enabled: false, revision: 9 })
    expect(api.change).not.toHaveBeenCalled()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    await button('重置设置').trigger('click')
    await flushPromises()
    expect(api.reset).toHaveBeenCalledWith(3, 9)
  })

  it('关闭时保留条目，重新开启前必须再次确认向模型发送匹配资料', async () => {
    api.setting.mockResolvedValue({ ...profile, memory: { enabled: false, revision: 10 } })
    const dialog = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel').mockResolvedValue(confirmed)
    await enter()
    await wrapper.get('.el-switch').trigger('click')
    await flushPromises()
    expect(dialog).toHaveBeenCalledOnce()
    expect(api.toggle).not.toHaveBeenCalled()
    await wrapper.get('.el-switch').trigger('click')
    await flushPromises()
    expect(api.toggle).toHaveBeenCalledWith({ enabled: true, revision: 10 })
  })

  it('切换租户后丢弃旧偏好响应，等待确认的旧操作不能在新租户重放', async () => {
    let finish!: (value: unknown) => void
    let confirm!: () => void
    api.preferences.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    vi.spyOn(ElMessageBox, 'confirm').mockImplementation(() => new Promise(resolve => { confirm = () => resolve(confirmed) }))
    await enter()
    await button('重置设置').trigger('click')
    user.tenantId = 8
    finish({ list: [{ content: '旧租户隐私' }] })
    confirm()
    await flushPromises()
    expect(wrapper.text()).not.toContain('旧租户隐私')
    expect(api.reset).not.toHaveBeenCalled()
  })
})
