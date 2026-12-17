import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { reactive } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Chat from '../../chat/index.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), visit: vi.fn(), agents: vi.fn(), teams: vi.fn(), create: vi.fn(), stream: vi.fn()
}))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: [
  'ai:application:query', 'ai:chat:query', 'ai:chat:create', 'ai:agent:query', 'ai:agent:run', 'ai:team:query'
] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/composables/useWebSocket', () => ({ useWebSocket: () => ({ onNotification: () => () => {} }) }))
vi.mock('@/api/ai/application', () => ({ applicationApi: api }))
vi.mock('@/api/ai/agent', () => ({
  getAgentConfigs: api.agents, getAgentConversations: async () => [], streamAgentChat: api.stream
}))
vi.mock('@/api/ai/agentTeam', () => ({ getAgentTeams: api.teams }))
vi.mock('@/api/ai/chat', () => ({ createConversation: api.create, getConversationList: async () => ({ list: [] }) }))
vi.mock('@/api/ai/model', () => ({ AI_MODEL_TYPE_TEXT: 'text' }))
vi.mock('@/components/MarkdownRenderer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../chat/components/MemoryDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../chat/components/MemoryAction.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../components/ExperienceAction.vue', () => ({ default: { template: '<div />' } }))

let chat: VueWrapper
const enter = async (aiApp: string) => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/ai/chat', component: Chat }] })
  await router.push({ path: '/ai/chat', query: { aiApp } })
  chat = mount(Chat, { global: {
    plugins: [router, ElementPlus],
    directives: { permission: () => {} },
    stubs: { ChatHistory: true, AgentStepTimeline: true, Checked: true, CaretRight: true, Loading: true }
  } })
  await flushPromises()
  return router
}

describe('应用中心进入对话', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.list.mockResolvedValue({ entries: [{ key: 'team:7' }, { key: 'agent:7' }] })
    api.agents.mockResolvedValue([{ id: 7, agentName: '分析助手', agentCode: 'same', status: 1 }])
    api.teams.mockResolvedValue([{ id: 7, teamName: '分析助手', teamCode: 'same', status: 1 }])
    api.visit.mockResolvedValue(undefined)
  })
  afterEach(() => {
    chat?.unmount()
    ElMessage.closeAll()
  })

  it('同名同号的团队与单 Agent 精确切换，不自动创建会话或发送消息', async () => {
    const router = await enter('team:7')
    expect(chat.get('.chat-title').text()).toBe('团队：分析助手')
    await router.push('/ai/chat?aiApp=agent:7')
    await flushPromises()
    expect(chat.get('.chat-title').text()).toBe('分析助手')
    expect(api.visit.mock.calls).toEqual([['team:7'], ['agent:7']])
    expect(api.create).not.toHaveBeenCalled()
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('停用或缺失目标时保持空选择，不能把请求转给第一个可用智能体', async () => {
    api.teams.mockResolvedValue([])
    await enter('team:7')
    expect(chat.text()).toContain('先选择一个 Agent 或团队')
    await chat.get('textarea').setValue('问题')
    expect(chat.get('.composer-actions .el-button--primary').attributes('disabled')).toBeDefined()
    expect(api.visit).not.toHaveBeenCalled()
  })

  it('缓存页面存在未发送的输入时不替换目标', async () => {
    const router = await enter('agent:7')
    await chat.get('textarea').setValue('尚未发送')
    await router.push('/ai/chat?aiApp=team:7')
    await flushPromises()
    expect(chat.get('.chat-title').text()).toBe('分析助手')
    expect((chat.get('textarea').element as HTMLTextAreaElement).value).toBe('尚未发送')
    expect(api.visit).toHaveBeenCalledTimes(1)
    expect(api.create).not.toHaveBeenCalled()
  })
})
