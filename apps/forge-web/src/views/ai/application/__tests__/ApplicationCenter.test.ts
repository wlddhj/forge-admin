import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { computed, defineComponent, nextTick, reactive, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApplicationDirectory } from '@/api/ai/application'
import { applicationPath, useApplicationEntry } from '@/composables/useApplicationEntry'
import AgentCreationEntry from '../../agent/config/components/AgentCreationEntry.vue'
import ApplicationCenter from '../index.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const api = vi.hoisted(() => ({ list: vi.fn(), visit: vi.fn(), favorite: vi.fn() }))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, accountType: 0, permissions: ['ai:application:query'] } })
vi.mock('@/api/ai/application', () => ({ applicationApi: api }))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/composables/useDict', () => ({
  useDict: () => ({
    dictData: computed(() => [{ dictValue: 'AGENT', dictLabel: '智能体' }, { dictValue: 'BOT', dictLabel: '智能员工' }]),
    getDictLabel: (key: string) => key === 'BOT' ? '智能员工' : '智能体'
  })
}))

const data = (): ApplicationDirectory => ({
  entries: [
    { key: 'agent:9', category: 'AGENT', name: '同名助手', description: '查询文档' },
    { key: 'team:9', category: 'AGENT', name: '同名助手', description: '交叉核对' },
    { key: 'bot:mine', category: 'BOT', name: '本人岗位', description: '定时巡检' }
  ],
  favorites: ['team:9', 'agent:9'],
  recent: ['bot:mine', 'team:9']
})
const page = { template: '<div />' }
const routerForTest = () => createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/ai/application', component: page },
    { path: '/ai/chat', component: page },
    { path: '/ai/bot', component: page }
  ]
})
let wrapper: VueWrapper
const openCenter = async () => {
  const router = routerForTest()
  await router.push('/ai/application')
  wrapper = mount(ApplicationCenter, { global: { plugins: [router, ElementPlus], stubs: { DictValue: true } } })
  await flushPromises()
  return router
}
const button = (label: string) => wrapper.findAll('button').find(b => b.text().includes(label))!
const descriptions = () => wrapper.findAll('.app-tile p').map(item => item.text())

beforeEach(() => {
  vi.resetAllMocks()
  store.tenantId = 7
  store.userInfo.userId = 71
  store.userInfo.accountType = 0
  store.userInfo.permissions = ['ai:application:query']
  api.list.mockResolvedValue(data())
  api.visit.mockResolvedValue(undefined)
  api.favorite.mockResolvedValue(undefined)
})
afterEach(() => {
  wrapper?.unmount()
  ElMessage.closeAll()
})

describe('应用中心', () => {
  it('平台账号创建后清除筛选并重新读取目录，不能用返回的 Agent 直接授予对话入口', async () => {
    store.userInfo.permissions.push('ai:agent:query', 'ai:agent:config')
    await openCenter()
    expect(button('创建 Agent')).toBeUndefined()
    store.userInfo.accountType = 2
    await nextTick()
    expect(button('创建 Agent')).toBeDefined()
    await button('我的常用').trigger('click')
    await wrapper.get('input').setValue('交叉')
    expect(descriptions()).toEqual(['交叉核对'])
    wrapper.getComponent(AgentCreationEntry).vm.$emit('success', { id: 77, agentCode: 'app-test', agentName: '无权对话' })
    await flushPromises()
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(descriptions()).toEqual(['查询文档', '交叉核对', '定时巡检'])
    expect(wrapper.text()).not.toContain('无权对话')
    expect(api.visit).not.toHaveBeenCalled()
  })

  it('按字典分类和用途搜索，空结果可清除，不触发访问', async () => {
    await openCenter()
    expect(wrapper.find('h1').exists()).toBe(false)
    expect(wrapper.find('header nav').exists()).toBe(true)
    await button('智能体').trigger('click')
    expect(descriptions()).toEqual(['查询文档', '交叉核对'])
    await wrapper.get('input').setValue('核对')
    expect(descriptions()).toEqual(['交叉核对'])
    await wrapper.get('input').setValue('巡检')
    expect(wrapper.text()).toContain('没有符合条件的应用')
    await button('清除筛选').trigger('click')
    expect(descriptions()).toHaveLength(3)
    expect(api.visit).not.toHaveBeenCalled()
  })

  it('收藏和最近使用按服务端顺序显示，收藏按钮独立于整卡导航', async () => {
    const router = await openCenter()
    await button('我的常用').trigger('click')
    expect(descriptions()).toEqual(['交叉核对', '查询文档'])
    await wrapper.get('.star').trigger('click')
    await flushPromises()
    expect(api.favorite).toHaveBeenCalledWith('team:9', false)
    expect(descriptions()).toEqual(['查询文档'])
    expect(router.currentRoute.value.path).toBe('/ai/application')
    await button('最近使用').trigger('click')
    expect(descriptions()).toEqual(['定时巡检', '交叉核对'])
    await button('团队对话').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/ai/chat')
    expect(router.currentRoute.value.query.aiApp).toBe('team:9')
    expect(api.visit).not.toHaveBeenCalled()
  })

  it('过滤缺少页面的入口和失效的收藏，不访问任意路径', async () => {
    const result = data()
    result.entries.push({ key: 'business:contract-review', name: '无权页面', category: 'BUSINESS', description: '' })
    result.entries.push({ key: 'https://example.org', name: '外部', category: 'BOT', description: '' })
    result.favorites = ['https://example.org', 'team:1', 'business:contract-review']
    api.list.mockResolvedValue(result)
    await openCenter()
    expect(descriptions()).toHaveLength(3)
    await button('我的常用').trigger('click')
    expect(descriptions()).toEqual([])
    expect(applicationPath('agent:9/../admin')).toBeUndefined()
    expect(applicationPath('team:9007199254740993')).toBe('/ai/chat')
    expect(applicationPath('business:contract-template-draft')).toBe('/contract/template')
    expect(applicationPath('template:github-project-inspection')).toBe('/ai/bot')
    expect(applicationPath('template:custom.audit_1')).toBe('/ai/bot')
    expect(applicationPath('template:../admin')).toBeUndefined()
    expect(applicationPath('template:https://example.org')).toBeUndefined()
    expect(applicationPath('template:' + 'a'.repeat(51))).toBeUndefined()
    expect(applicationPath('business:workflow-callback-diagnosis')).toBe('/workflow/instance')
  })

  it('切换租户与账号时丢弃旧请求和旧筛选，未选租户不发请求', async () => {
    let finish!: (value: ApplicationDirectory) => void
    api.list.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    await openCenter()
    store.tenantId = 0
    await nextTick()
    expect(wrapper.text()).toContain('请先切换到具体租户')
    expect(api.list).toHaveBeenCalledTimes(1)
    api.list.mockResolvedValue({ entries: [], favorites: [], recent: [] })
    store.tenantId = 8
    await flushPromises()
    finish(data())
    await flushPromises()
    expect(wrapper.text()).toContain('暂无可用应用')
    expect(descriptions()).toEqual([])
    store.userInfo.userId = 72
    await flushPromises()
    expect(api.list).toHaveBeenCalledTimes(3)
  })

  it('加载失败提供重试，收藏失败重新加载有效目录', async () => {
    api.list.mockRejectedValueOnce(new Error())
    await openCenter()
    await button('重试').trigger('click')
    await flushPromises()
    api.favorite.mockRejectedValueOnce(new Error())
    api.list.mockResolvedValue({ entries: [], favorites: [], recent: [] })
    await wrapper.get('.star').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('暂无可用应用')
  })
})

describe('目标页导航', () => {
  const target = async (key: string, open: (key: string, current: () => boolean) => Promise<boolean>) => {
    const router = routerForTest()
    await router.push({ path: '/ai/chat', query: { aiApp: key, tab: 'history' } })
    wrapper = mount(defineComponent({
      setup() { useApplicationEntry('/ai/chat', open) },
      template: '<div />'
    }), { global: { plugins: [router] } })
    await flushPromises()
    return router
  }

  it('入口关闭时旧业务地址不加载目录或登记访问，保留历史参数并正常加载列表', async () => {
    const router = routerForTest()
    router.addRoute({ path: '/contract/template', component: page })
    const fallback = vi.fn()
    const open = vi.fn()
    useBusinessAiStore().enabled = false
    await router.push('/contract/template?aiApp=business:contract-template-draft&aiTask=19')
    wrapper = mount(defineComponent({
      setup() { useApplicationEntry('/contract/template', open, undefined, fallback) },
      template: '<div />'
    }), { global: { plugins: [router] } })
    await flushPromises()
    expect(api.list).not.toHaveBeenCalled()
    expect(open).not.toHaveBeenCalled()
    expect(api.visit).not.toHaveBeenCalled()
    expect(fallback).toHaveBeenCalledOnce()
    expect(router.currentRoute.value.query).toEqual({ aiTask: '19' })
  })

  it('只在页面确认目标后登记，消费导航参数且不删除其他查询参数', async () => {
    let complete!: (ok: boolean) => void
    const router = await target('team:9', () => new Promise(resolve => { complete = resolve }))
    expect(api.visit).not.toHaveBeenCalled()
    complete(true)
    await flushPromises()
    expect(api.visit).toHaveBeenCalledWith('team:9')
    expect(router.currentRoute.value.query).toEqual({ tab: 'history' })
  })

  it('伪造入口、撤权或跨页面链接不能应用或登记', async () => {
    const open = vi.fn().mockResolvedValue(true)
    const router = await target('agent:999', open)
    await router.push('/ai/chat?aiApp=bot:mine')
    await flushPromises()
    store.userInfo.permissions = []
    await router.push('/ai/chat?aiApp=agent:9')
    await flushPromises()
    expect(open).not.toHaveBeenCalled()
    expect(api.visit).not.toHaveBeenCalled()
  })

  it('目标加载期间切换身份或主动中止都不计入最近使用', async () => {
    let complete!: (ok: boolean) => void
    const open = vi.fn().mockImplementationOnce(() => new Promise(resolve => { complete = resolve })).mockResolvedValue(false)
    const router = await target('team:9', open)
    store.tenantId = 8
    complete(true)
    await flushPromises()
    await router.push('/ai/chat?aiApp=agent:9')
    await flushPromises()
    expect(api.visit).not.toHaveBeenCalled()
  })
})
