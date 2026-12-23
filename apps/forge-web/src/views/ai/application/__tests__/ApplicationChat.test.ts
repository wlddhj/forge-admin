import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { reactive } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Chat from '../../chat/index.vue'
import { prepareStart } from '../../assistant/start'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const api = vi.hoisted(() => ({
  setting: vi.fn(), get: vi.fn(), models: vi.fn(), messages: vi.fn(), post: vi.fn(), turn: vi.fn(),
  list: vi.fn(), visit: vi.fn(), agents: vi.fn(), teams: vi.fn(), create: vi.fn(), stream: vi.fn(),
  sources: vi.fn(), citation: vi.fn(), detail: vi.fn(),
  run: vi.fn(), steps: vi.fn(), runs: vi.fn(), listen: vi.fn(), review: vi.fn(), decide: vi.fn()
}))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: [
  'ai:application:query', 'ai:chat:query', 'ai:chat:create', 'ai:agent:query', 'ai:agent:run', 'ai:team:query'
] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/composables/useWebSocket', () => ({ useWebSocket: () => ({
  onNotification: (listener: unknown) => {
    api.listen(listener)
    return () => {}
  }
}) }))
vi.mock('@/api/ai/assistant', () => ({ assistantApi: api }))
vi.mock('@/api/ai/experiencePlus', () => ({ methodApi: api }))
vi.mock('@/utils/sse', () => ({ createSSE: () => ({ connectPost: api.post, abort: vi.fn() }) }))
vi.mock('@/api/ai/application', () => ({ applicationApi: api }))
vi.mock('@/api/ai/agent', () => ({
  getAgentConfigs: api.agents, getAgentConversations: async () => [], streamAgentChat: api.stream,
  getAgentRun: api.run, getAgentChatSources: api.sources, getAgentChatProgress: api.steps, getAgentRuns: api.runs,
  getChatApproval: api.review, decideChatApproval: api.decide
}))
vi.mock('@/api/ai/agentAccess', () => ({ agentAccessApi: { citation: api.citation } }))
vi.mock('../../agent/run/components/RunDetailDrawer.vue', () => ({ __esModule: true, default: {
  setup() { return { open: api.detail } }, template: '<div />'
} }))
vi.mock('@/api/ai/agentTeam', () => ({ getAgentTeams: api.teams }))
vi.mock('@/api/ai/chat', () => ({ createConversation: api.create, getConversationMessages: api.messages, getConversationList: async () => ({ list: [] }) }))
vi.mock('@/api/ai/model', () => ({ AI_MODEL_TYPE_TEXT: 'text', getModelList: api.models }))
vi.mock('@/components/MarkdownRenderer.vue', () => ({ default: { props: ['content'], template: '<div>{{ content }}</div>' } }))
vi.mock('../../chat/components/MemoryDrawer.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../chat/components/MemoryAction.vue', () => ({ default: { template: '<div />' } }))
vi.mock('../../components/ExperienceAction.vue', () => ({ default: { template: '<div />' } }))

let chat: VueWrapper
const enter = async (aiApp?: string, start?: ReturnType<typeof prepareStart>) => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/ai/chat', component: Chat }] })
  await router.push(start || { path: '/ai/chat', query: { aiApp } })
  chat = mount(Chat, { global: {
    plugins: [router, ElementPlus],
    directives: { permission: () => {} },
    stubs: {
      ChatHistory: {
        template: `<button class="history-stub" @click="$emit('select', {conversationId:99})" />`,
        methods: { clearSearch() {} }
      },
      DictValue: true,
      Checked: true, CaretRight: true, Loading: true, CircleCheckFilled: true, CircleCloseFilled: true, WarningFilled: true
    }
  } })
  await flushPromises()
  return router
}

const rights = [...store.userInfo.permissions]
const profile = {
  targetKey: 'team:7', targets: [{ key: 'team:7', name: '分析助手' }], methodEpoch: 2, revision: 1, unavailable: false
}
const choice = { methodId: '9007199254740995', methodEpoch: 2 }
const sendQuestion = async () => {
  await chat.get('textarea').setValue('查 Issue')
  await chat.get('.composer-actions .el-button--primary').trigger('click')
  await flushPromises()
}

const pending = { runId: '9007199254740995', todoId: '9007199254740997', status: 'PENDING' }
const preview = {
  todo: pending, canApprove: true, canReject: true, version: 'a'.repeat(64), firstApproval: true, unavailable: false,
  calls: [{ title: 'GitHub · Issue 详情 · github/github-mcp-server', external: true,
    adapter: 'github', parameters: { issue_number: '110' } }]
}
const startApproval = async (...rights: string[]) => {
  store.userInfo.permissions.push(...rights)
  api.stream.mockImplementation(async (_, send) => send({
    event: 'APPROVAL_REQUIRED', data: { runId: pending.runId, todoId: pending.todoId }
  }))
  await enter('agent:7')
  vi.useFakeTimers()
  await sendQuestion()
}

describe('应用中心与个人助手进入对话', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.permissions = [...rights]
    api.setting.mockResolvedValue(profile)
    api.get.mockResolvedValue({ id: choice.methodId, title: '汇总方法', instructions: '个人汇总步骤' })
    api.models.mockResolvedValue([{ id: 3, modelName: '文本模型', status: 1, isDefault: 1 }])
    api.create.mockResolvedValue({ id: 71, modelId: 3 })
    api.messages.mockResolvedValue([])
    api.list.mockResolvedValue({ entries: [{ key: 'team:7' }, { key: 'agent:7' }] })
    api.agents.mockResolvedValue([{ id: 7, agentName: '分析助手', agentCode: 'same', status: 1 }])
    api.teams.mockResolvedValue([{ id: 7, teamName: '分析助手', teamCode: 'same', status: 1 }])
    api.visit.mockResolvedValue(undefined)
  })
  afterEach(() => {
    chat?.unmount()
    ElMessage.closeAll()
    vi.useRealTimers()
  })

  const runId = '9007199254740993'
  const sources = {
    runId, retryTarget: { team: true, code: 'original', name: '原团队' }, issue: 'TIMEOUT',
    skills: [{ ref: 'evidence-check@1', name: '证据核对' }], diagnostics: true, modelSteps: 1, tokensIn: 8, tokensOut: 3,
    tools: [
      { seq: 2, title: '文档检索', success: true, agentId: '52', stepId: '9007199254740998',
        citations: [{ index: 3, documentId: '7', field: 'content', start: 3, end: 4 }] },
      { seq: 3, title: 'GITHUB · Issue 列表 · github/github-mcp-server', success: false, mcp: true, citations: [] }
    ]
  }
  const button = (label: string) => chat.findAll('button').find(item => item.text() === label)!
  const drawerButton = (label: string) => Array.from(document.querySelectorAll<HTMLButtonElement>('.el-drawer button'))
    .find(item => item.textContent?.trim() === label)!
  const openHistory = async (inputSummary = '历史问题') => {
    api.runs.mockResolvedValue({ records: [{ id: runId, inputSummary,
      status: 'SUCCEEDED', chatIssue: 'TIMEOUT', finalAnswer: '部分回答' }] })
    await enter('agent:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
  }

  it('实时总结保留未关联提示，普通回答不自行推断成员来源', async () => {
    api.stream.mockImplementation(async (_, send) => {
      send({ event: 'STEP_START', node: 'summary', data: { runId, seq: 16 } })
      send({ event: 'STEP_END', node: 'summary', data: { runId, seq: 16, status: 'SUCCESS',
        conclusions: 0, conflicts: 0, missing: 0, omitted: 0, unlinked: true, teamReceipt: '秘密' } })
      send({ event: 'FINAL', data: { runId, answer: '历史格式的总结' } })
    })
    await enter('team:7')
    await sendQuestion()
    expect(chat.get('.process-toggle').text()).toContain('未逐条关联来源')
    expect(chat.text()).toContain('历史格式的总结')
    expect(chat.text()).not.toMatch(/秘密|第 1 轮/)
    expect(api.sources).not.toHaveBeenCalled()
  })

  it('协作总结按结论定位上游文档，重新核验丢弃本地片段及已撤权结论', async () => {
    store.userInfo.permissions.push('ai:agent:knowledge', 'ai:document:query')
    const teamResult = {
      findings: [{ text: '重新核对口径', conflict: true, contributions: [
        { ref: '2.1', name: '综合分析', upstream: false, toolSeqs: [] },
        { ref: '1.1', name: '核查员', upstream: false, toolSeqs: [] },
        { ref: '1.2', name: '核查员', upstream: true, toolSeqs: [2] }
      ] }],
      missing: ['1.3'], omitted: ['1.4'], unlinked: false, hidden: 0
    }
    api.sources.mockResolvedValueOnce({ ...sources, teamResult }).mockResolvedValueOnce({
      ...sources, tools: [], restricted: true, teamResult: { ...teamResult, findings: [], hidden: 1 }
    })
    api.citation.mockResolvedValue({ fileName: '准则.md', snippet: '核验用片段' })
    api.runs.mockResolvedValue({ records: [{ id: runId, teamId: '7', status: 'SUCCEEDED', finalAnswer: '已总结' }] })
    api.steps.mockResolvedValue([{ event: 'STEP_END', node: 'summary', data: { runId, seq: 19, status: 'SUCCESS',
      conclusions: 2, conflicts: 1, missing: 1, omitted: 1, teamReceipt: '绝不透传' } }])
    await enter('team:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    await chat.get('.process-toggle').trigger('click')
    await flushPromises()
    expect(chat.get('.process-toggle').text()).toContain('2 条结论 · 1 处分歧待核实 · 1 项缺失 · 1 项超出预算')
    expect(chat.text()).not.toContain('绝不透传')
    expect(api.sources).not.toHaveBeenCalled()
    await button('本轮来源').trigger('click')
    await flushPromises()
    const panel = () => document.querySelector('.team-result')!
    expect(panel().querySelector('details[open] strong')?.textContent).toBe('重新核对口径')
    expect(panel().textContent).toContain('上游交付')
    expect(panel().textContent).toContain('第 1 轮 #2')
    expect(panel().textContent).toContain('缺少有效交付 · 第 1 轮 #3')
    expect(panel().textContent).toContain('超出总结输入预算 · 第 1 轮 #4')
    expect(document.querySelectorAll('.citations')).toHaveLength(1)
    panel().querySelector<HTMLButtonElement>('.citations button')!.click()
    await flushPromises()
    expect(api.citation.mock.calls).toEqual([['52', '9007199254740998', 3]])
    expect(panel().textContent).toContain('核验用片段')
    drawerButton('重新核验').click()
    await flushPromises()
    expect(api.sources.mock.calls).toEqual([[runId], [runId]])
    expect(panel().textContent).toContain('有 1 条结论或分歧因来源失效或权限变化已隐藏')
    expect(document.body.textContent).not.toMatch(/重新核对口径|核验用片段/)
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('按需展开本轮来源，保留过滤前的引用序号，诊断单独鉴权，运行只传原编号', async () => {
    store.userInfo.permissions.push('ai:agent:knowledge', 'ai:document:query')
    api.sources.mockResolvedValue(sources)
    api.citation.mockResolvedValue({ fileName: '准则.md', snippet: '可读片段' })
    await openHistory()
    expect(api.sources).not.toHaveBeenCalled()
    expect(chat.text()).toContain('执行超时')
    await button('本轮来源').trigger('click')
    await flushPromises()
    expect(api.sources).toHaveBeenCalledWith(runId)
    expect(document.body.textContent).toContain('evidence-check@1')
    expect(document.body.textContent).toContain('github/github-mcp-server')
    expect(document.body.textContent).toContain('输入 8 / 输出 3')
    expect(drawerButton('MCP 诊断')).toBeUndefined()
    expect(api.citation).not.toHaveBeenCalled()
    document.querySelector<HTMLButtonElement>('.citations button')!.click()
    await flushPromises()
    expect(api.citation.mock.calls).toEqual([['52', '9007199254740998', 3]])
    expect(document.body.textContent).toContain('可读片段')
    drawerButton('查看运行详情').click()
    await vi.waitFor(() => expect(api.detail).toHaveBeenCalledWith(runId))
    expect(api.stream).not.toHaveBeenCalled()
    store.tenantId = 11
    await flushPromises()
    expect(document.body.textContent).not.toContain('可读片段')
  })

  it('团队正常结束也能提示恢复入口，复用的成员在进度里单独标出', async () => {
    api.sources.mockResolvedValue({ ...sources, recovery: {
      failed: [{ ref: '1.2', name: '库存助手' }], waiting: [], reused: [{ ref: '1.1', name: '统计助手' }]
    } })
    api.stream.mockImplementationOnce(async (_, send) => {
      send({ event: 'STEP_END', node: 'summary', data: { runId, seq: 8, status: 'SUCCESS',
        conclusions: 1, conflicts: 0, missing: 1, omitted: 0, recoverable: true } })
      send({ event: 'FINAL', data: { runId, answer: '缺少库存数据' } })
    }).mockImplementationOnce(async (_, send) => {
      const task = { runId: '110', round: 1, assignment: 1, agentName: '统计助手', status: 'SUCCESS' }
      send({ event: 'STEP_END', node: 'supervisor', data: { ...task, seq: 9, deliverable: '销量' } })
      send({ event: 'STEP_END', node: 'expert_report', data: { ...task, seq: 10, delivered: true, reused: true } })
      send({ event: 'FINAL', data: { runId: '110', answer: '补齐后的回答' } })
    })
    await enter('team:7')
    await sendQuestion()
    expect(api.sources).not.toHaveBeenCalled()
    await button('核对并恢复').trigger('click')
    await flushPromises()
    drawerButton('确认恢复').click()
    await flushPromises()
    expect(api.stream.mock.calls[1][0].recoverAssignments).toEqual(['1.2'])
    await chat.findAll('.process-toggle')[1].trigger('click')
    expect(chat.text()).toContain('沿用原交付')
    expect(chat.text()).not.toContain('核对并恢复')
  })

  it('按原位置选择失败分派，核对账单和原题后只提交所选位置一次', async () => {
    store.userInfo.permissions.push('ai:cost:query')
    const recovery = { failed: [{ ref: '1.2', name: '核查员' }, { ref: '2.2', name: '核查员' }],
      waiting: [{ ref: '2.3', name: '复核' }], reused: [{ ref: '1.1', name: '统计' }] }
    const bill = { actualCalls: '2', total: '3', inputTokens: '126', outputTokens: '37', spent: 0.006,
      held: 0.04, pending: '1', unpriced: '0', missing: '0', estimated: '1' }
    api.sources.mockResolvedValue({ ...sources, recovery, teamBills: [
      { ...bill, agentId: null, name: null }, { ...bill, agentId: '76', name: '核查员' }
    ] })
    api.stream.mockImplementation(async (_, send) => send({ event: 'FINAL', data: { runId: '109', answer: '恢复后的回答' } }))
    await openHistory()
    await button('本轮来源').trigger('click')
    await flushPromises()
    const drawer = () => document.querySelector('.el-drawer')!
    expect(drawer().textContent).toContain('可恢复 2 项失败分派')
    expect(drawer().textContent).toContain('主管与总结等公共调用')
    expect(drawer().textContent).toContain('待核对 1 笔')
    expect(drawer().textContent).toContain('¥0.012')
    expect(drawer().textContent).toContain('预留 ¥0.04')
    drawerButton('核对并恢复').click()
    await flushPromises()
    expect(drawer().querySelector<HTMLTextAreaElement>('#retry-question')!.readOnly).toBe(true)
    expect(drawer().textContent).toContain('沿用已有交付 · 1 项')
    expect(drawer().textContent).toContain('等待上游交付 · 1 项')
    const options = drawer().querySelectorAll<HTMLInputElement>('.recovery input[type=checkbox]')
    expect(options).toHaveLength(2)
    options[0].click()
    await flushPromises()
    options[1].click()
    await flushPromises()
    expect(drawerButton('确认恢复').disabled).toBe(true)
    options[1].click()
    await flushPromises()
    drawerButton('更新账单').click()
    await flushPromises()
    expect(drawer().textContent).toContain('已选 1 / 2')
    expect(api.stream).not.toHaveBeenCalled()
    const submit = drawerButton('确认恢复')
    submit.click()
    submit.click()
    await flushPromises()
    expect(api.stream).toHaveBeenCalledTimes(1)
    expect(api.stream.mock.calls[0][0]).toEqual({ teamCode: 'original', retryOfRunId: runId, confirmed: true,
      conversationId: 99, content: '历史问题', recoverAssignments: ['2.2'] })
  })

  it('仅总结失败时可单独恢复，未获费用权限看不到成员账单', async () => {
    api.sources.mockResolvedValue({ ...sources, recovery: { failed: [], waiting: [], reused: [{ ref: '1.1', name: '统计' }] },
      teamBills: [{ name: '不可见的用量' }] })
    api.stream.mockImplementation(async (_, send) => send({ event: 'FINAL', data: { runId: '110', answer: '新总结' } }))
    await openHistory()
    await button('核对并重试').trigger('click')
    await flushPromises()
    expect(document.body.textContent).toContain('仅重新总结')
    expect(document.body.textContent).not.toContain('不可见的用量')
    drawerButton('确认恢复').click()
    await flushPromises()
    expect(api.stream.mock.calls[0][0].recoverAssignments).toEqual([])
  })

  it('主动确认使用原目标、新文本与原会话，不带入草稿，双击不重复启动', async () => {
    store.userInfo.permissions.push('ai:mcp:query')
    api.sources.mockResolvedValue(sources)
    api.stream.mockImplementation(async (_, send) => send({ event: 'FINAL', data: { runId: '107', answer: '新回答' } }))
    await openHistory()
    await chat.get('textarea').setValue('未发送草稿')
    await button('核对并重试').trigger('click')
    await flushPromises()
    expect(api.stream).not.toHaveBeenCalled()
    expect(drawerButton('MCP 诊断')).toBeTruthy()
    const input = document.querySelector<HTMLTextAreaElement>('#retry-question')!
    expect(input.value).toBe('历史问题')
    input.value = '修改过的问题'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    const submit = drawerButton('确认重试')
    submit.click()
    submit.click()
    await flushPromises()
    expect(api.stream).toHaveBeenCalledTimes(1)
    expect(api.stream.mock.calls[0][0]).toEqual({ teamCode: 'original', retryOfRunId: runId, confirmed: true,
      conversationId: 99, content: '修改过的问题' })
    expect(chat.text()).toContain('部分回答')
    expect(chat.text()).toContain('新回答')
    expect(chat.text()).toContain('重试自 #' + runId)
    expect(chat.text()).toContain('已重试 #107')
    expect((chat.get('textarea').element as HTMLTextAreaElement).value).toBe('未发送草稿')
    expect(api.create).not.toHaveBeenCalled()
  })

  it('不可提交已截断的历史问题，撤权时清除抽屉内容', async () => {
    api.sources.mockResolvedValue(sources)
    await openHistory('字'.repeat(400))
    await button('核对并重试').trigger('click')
    await flushPromises()
    expect(document.querySelector<HTMLTextAreaElement>('#retry-question')!.value).toBe('')
    expect(drawerButton('确认重试').disabled).toBe(true)
    store.userInfo.permissions = ['ai:agent:query']
    await flushPromises()
    expect(document.body.textContent).not.toContain('原团队')
    expect(button('核对并重试')).toBeUndefined()
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('打开后原权限已撤销，服务端不给出目标时禁止重试', async () => {
    api.sources.mockResolvedValue({ ...sources, restricted: true, retryTarget: null, tools: [] })
    await openHistory()
    await button('核对并重试').trigger('click')
    await flushPromises()
    expect(drawerButton('确认重试')).toBeUndefined()
    expect(document.body.textContent).toContain('当前无法重试')
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('实时工具超时后保留模型回答，执行失权后不提供重试入口', async () => {
    api.stream.mockImplementationOnce(async (_, send) => {
      send({ event: 'TOOL_RESULT', data: { seq: 2, runId, status: 'FAILED', failureCode: 'TIMEOUT' } })
      send({ event: 'FINAL', data: { runId, answer: '保留回答' } })
    }).mockImplementationOnce(async (_, send) => send({ event: 'ERROR', data: { runId: '35', failureCode: 'ACCESS_DENIED' } }))
    await enter('agent:7')
    await sendQuestion()
    expect(chat.text()).toContain('查询超时')
    expect(chat.text()).toContain('保留回答')
    await sendQuestion()
    expect(chat.findAll('.issue')[1].text()).toContain('权限不足')
    expect(chat.findAll('.issue')[1].find('button').exists()).toBe(false)
    expect(api.sources).not.toHaveBeenCalled()
  })

  it('对话二次确认只提交一次，原运行完成后清除敏感参数，迟到的轮询不能重新开放审批', async () => {
    const approved = { ...pending, status: 'APPROVED' }
    let resolve!: (value: unknown) => void
    api.review.mockResolvedValue(preview)
    api.decide.mockReturnValue(new Promise(finish => { resolve = finish }))
    api.run.mockResolvedValueOnce({ status: 'WAITING_APPROVAL', chatApproval: pending })
      .mockResolvedValue({ status: 'SUCCEEDED', chatApproval: approved, finalAnswer: '工具查询已完成' })
    api.steps.mockResolvedValue([])
    await startApproval('ai:agent:approve', 'ai:agent:reject')
    expect(chat.get('.approval-card').text()).toContain('Issue 编号')
    expect(chat.text()).toContain('外部服务')
    expect(chat.text()).toContain('首次审批')
    await chat.get('.approve').trigger('click')
    await chat.get('.confirmation textarea').setValue(' 同意读取 ')
    expect(api.decide).not.toHaveBeenCalled()
    const confirm = chat.get('.confirm')
    await Promise.all([confirm.trigger('click'), confirm.trigger('click')])
    expect(api.decide.mock.calls).toEqual([[pending.runId, {
      todoId: pending.todoId, approved: true, version: preview.version, comment: '同意读取'
    }]])
    resolve(approved)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(3100)
    expect(chat.find('.approval-card').exists()).toBe(false)
    expect(chat.text()).not.toContain('github/github-mcp-server')
    expect(chat.get('.approval-result').text()).toContain('正在恢复原运行')
    await vi.advanceTimersByTimeAsync(3100)
    expect(chat.text()).toContain('工具查询已完成')
    expect(api.stream).toHaveBeenCalledTimes(1)
    expect(api.steps.mock.calls).toEqual([[pending.runId]])
  })

  it('没有审批资格时不请求参数，只有驳回权限时不能通过，驳回结论与最终回答独立', async () => {
    const rejected = { ...pending, status: 'REJECTED' }
    api.review.mockResolvedValue(preview)
    api.decide.mockResolvedValue(rejected)
    api.run.mockResolvedValue({ status: 'SUCCEEDED', chatApproval: rejected, finalAnswer: '本次未查询' })
    api.steps.mockResolvedValue([])
    await startApproval()
    expect(api.review).not.toHaveBeenCalled()
    expect(chat.get('.approval-card').text()).toContain('等待有权限的审批人')
    store.userInfo.permissions.push('ai:agent:reject')
    await flushPromises()
    expect(chat.find('.approve').exists()).toBe(false)
    await chat.get('.reject').trigger('click')
    await chat.get('.confirm').trigger('click')
    await flushPromises()
    expect(api.decide.mock.calls[0][1].approved).toBe(false)
    expect(chat.text()).toContain('正在结束本轮调用')
    await vi.advanceTimersByTimeAsync(3100)
    expect(chat.text()).toContain('本次未查询')
    expect(chat.get('.approval-result dict-value-stub').attributes('value')).toBe('REJECTED')
  })

  it('提交超时只读刷新，另一节点已办理时不重复提交', async () => {
    api.review.mockResolvedValueOnce(preview).mockResolvedValueOnce({ todo: { ...pending, status: 'APPROVED' } })
    api.decide.mockRejectedValue(new Error('unknown'))
    await startApproval('ai:agent:approve')
    await chat.get('.approve').trigger('click')
    await chat.get('.confirm').trigger('click')
    await flushPromises()
    expect(chat.text()).toContain('未能确认提交结果')
    expect(chat.find('.approve').exists()).toBe(false)
    await chat.get('.refresh').trigger('click')
    await flushPromises()
    expect(chat.text()).toContain('正在恢复原运行')
    expect(api.review).toHaveBeenCalledTimes(2)
    expect(api.decide).toHaveBeenCalledTimes(1)
    expect(api.stream).toHaveBeenCalledTimes(1)
  })

  it('连续提审要重新核对，前一张卡的确认、意见和重复推送不能覆盖新请求', async () => {
    const next = { ...pending, todoId: '9007199254740998' }
    api.review.mockResolvedValueOnce(preview).mockResolvedValueOnce({
      ...preview, todo: next, version: 'b'.repeat(64), firstApproval: false, canApprove: false,
      calls: [], unavailable: true
    })
    await startApproval('ai:agent:approve', 'ai:agent:reject')
    await chat.get('.approve').trigger('click')
    await chat.get('.confirmation textarea').setValue('第一轮')
    const request = (todoId: string) => api.listen.mock.calls[0][0]({
      type: 'AGENT_RUN_EVENT', relatedId: pending.runId,
      content: JSON.stringify({ event: 'APPROVAL_REQUIRED', data: { runId: pending.runId, todoId } })
    })
    await request(next.todoId)
    await flushPromises()
    await request(pending.todoId)
    api.run.mockResolvedValueOnce({ id: pending.runId, status: 'WAITING_APPROVAL', chatApproval: next })
    await api.listen.mock.calls[0][0]({ type: 'AGENT_RUN_STATUS', relatedId: pending.runId })
    await flushPromises()
    expect(chat.text()).toContain(next.todoId)
    expect(chat.text()).toContain('无法核对全部调用')
    expect(chat.find('.approve').exists()).toBe(false)
    expect(chat.find('.confirm').exists()).toBe(false)
    await chat.get('.reject').trigger('click')
    expect((chat.get('.confirmation textarea').element as HTMLTextAreaElement).value).toBe('')
    expect(api.decide).not.toHaveBeenCalled()
    expect(api.review).toHaveBeenCalledTimes(2)
  })

  it('历史中已处理的待办只显示结论，未办预览返回前切换租户丢弃旧请求', async () => {
    let finish!: (value: unknown) => void
    api.review.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    api.runs.mockResolvedValue({ records: [
      { id: pending.runId, status: 'WAITING_APPROVAL', chatApproval: pending },
      { id: '51', status: 'SUCCEEDED', chatApproval: { runId: '51', todoId: '41', status: 'REJECTED' } }
    ] })
    store.userInfo.permissions.push('ai:agent:approve')
    await enter('agent:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    expect(chat.get('.approval-result').text()).toContain('待办 #41')
    expect(chat.text()).toContain('审批已驳回')
    expect(button('核对并重试')).toBeUndefined()
    expect(api.review.mock.calls).toEqual([[pending.runId]])
    store.tenantId = 8
    finish(preview)
    await flushPromises()
    expect(chat.text()).not.toContain('github/github-mcp-server')
    expect(chat.find('.approval-card').exists()).toBe(false)
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('另一节点处理审批后，轮询清除待办提示并补录缺失的工具结果，不重复实时步骤', async () => {
    const runId = '9007199254740993'
    api.stream.mockImplementation(async (_, send) => {
      send({ event: 'STEP_END', node: 'approval', name: '人工确认',
        data: { seq: 1, status: 'INTERRUPTED', output: '等待人工确认' } })
      send({ event: 'APPROVAL_REQUIRED', data: { runId } })
    })
    api.run.mockResolvedValueOnce({ status: 'RUNNING' }).mockResolvedValueOnce({ status: 'SUCCEEDED', finalAnswer: '未取得数据' })
    api.steps.mockResolvedValue([
      { event: 'STEP_END', node: 'approval', name: '', data: { runId, seq: 1, status: 'INTERRUPTED' } },
      { event: 'TOOL_RESULT', node: 'tools', name: 'tool', data: { runId, seq: 2, toolTitle: 'Issue 详情',
        serviceCode: 'GITHUB_ISSUES', status: 'FAILED', failureCode: 'ACCESS_DENIED', output: '不可展示的外部结果' } }
    ])
    await enter('agent:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.text()).toContain('已生成待办')
    await vi.advanceTimersByTimeAsync(3000)
    expect(chat.text()).not.toContain('等待人工确认')
    expect(chat.text()).toContain('人工审批已处理')
    expect(api.steps).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(6000)
    expect(api.run).toHaveBeenCalledWith(runId, true)
    expect(api.steps.mock.calls).toEqual([[runId]])
    expect(chat.text()).not.toContain('人工审批已处理')
    expect(chat.findAll('.step-title').map(item => item.text())).toEqual(['人工确认', 'Issue 详情'])
    expect(chat.text()).toContain('权限不足或工具已关闭')
    expect(chat.text()).not.toContain('不可展示的外部结果')
  })

  it('团队同一专家的两个分派独立更新，跨节点审批补录只合并原分派的工具和汇报', async () => {
    const id = '9007199254740998'
    const event = (node: string, seq: number, assignment?: number, data: object = {}, type = 'STEP_END') => ({
      node, event: type, name: '内部指令', data: { runId: id, seq, round: 1, assignment, status: 'SUCCESS',
        agentName: '审核专家', output: '内部汇报', args: '内部参数', ...data }
    })
    const first = event('supervisor', 2, 1)
    const second = event('supervisor', 3, 2)
    const report = event('expert_report', 7, 2)
    const interrupted = event('expert_approval', 6, 1, { status: 'INTERRUPTED' })
    const approved = event('expert_resume', 9, 1, { approval: 'APPROVED' })
    const tool = event('expert_tools', 10, 1, { toolTitle: '文档检索', matchCount: 3 }, 'TOOL_RESULT')
    const complete = event('expert_report', 11, 1)
    api.stream.mockImplementation(async (_, send) => {
      send(event('supervisor', 1))
      send(second)
      send(first)
      send(report)
      send(interrupted)
      send({ event: 'APPROVAL_REQUIRED', data: { runId: id } })
    })
    api.steps.mockResolvedValue([first, second, interrupted, report, approved, tool, complete])
    await enter('team:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.get('.process-toggle').text()).toContain('1 项分派等待审批')
    expect(chat.findAll('.assignment').map(row => row.get('.ordinal').text())).toEqual(['#1', '#2'])
    expect(chat.findAll('.outcome').map(row => row.text())).toEqual(['等待审批', '已汇报'])
    const notify = (frame: object) => api.listen.mock.calls[0][0]({
      type: 'AGENT_RUN_EVENT', relatedId: id, content: JSON.stringify(frame)
    })
    await notify(event('expert_pool', 4, undefined, { status: 'INTERRUPTED' }))
    expect(chat.get('.process-toggle').text()).toContain('1 项分派等待审批')
    await notify(approved)
    await notify(event('expert_tools', 10, 1, { toolTitle: '文档检索' }, 'TOOL_CALL'))
    expect(chat.findAll('.assignment')[0].get('.tool-card').text()).toContain('文档检索')
    expect(chat.findAll('.assignment')[1].find('.tool-card').exists()).toBe(false)
    await notify(tool)
    await notify({ event: 'FINAL', data: { runId: id, answer: '团队完成' } })
    await vi.advanceTimersByTimeAsync(3100)
    expect(chat.get('.process-toggle').text()).toContain('已汇报 2 / 2')
    await chat.get('.process-toggle').trigger('click')
    await chat.findAll('.task-head')[0].trigger('click')
    expect(chat.findAll('.tool-card')).toHaveLength(1)
    expect(chat.get('.tool-card').text()).toContain('命中 3 篇文档')
    expect(chat.text()).not.toMatch(/内部|等待审批/)
    expect(api.stream).toHaveBeenCalledTimes(1)
    expect(api.steps.mock.calls).toEqual([[id]])
  })

  it('断线后发现团队待办时立即补齐分派，同一个待办不反复拉取步骤', async () => {
    const runId = '532'
    api.stream.mockImplementation(async (_, send, error) => {
      send({ event: 'STEP_START', node: 'supervisor', data: { runId, seq: 1, round: 1 } })
      error('断开连接')
    })
    api.run.mockResolvedValue({ id: runId, status: 'WAITING_APPROVAL' })
    const data = { runId, round: 1, assignment: 1, agentName: '单据专家' }
    api.steps.mockResolvedValue([
      { event: 'STEP_END', node: 'supervisor', data: { runId, seq: 1, round: 1, status: 'SUCCESS' } },
      { event: 'STEP_END', node: 'supervisor', data: { ...data, seq: 2, status: 'SUCCESS' } },
      { event: 'STEP_END', node: 'expert_approval', data: { ...data, seq: 4, status: 'INTERRUPTED' } }
    ])
    await enter('team:7')
    vi.useFakeTimers()
    await sendQuestion()
    await vi.advanceTimersByTimeAsync(6500)
    expect(chat.get('.member').text()).toBe('单据专家')
    expect(chat.get('.outcome').text()).toBe('等待审批')
    expect(api.run).toHaveBeenCalledTimes(3)
    expect(api.steps.mock.calls).toEqual([[runId]])
    expect(api.stream).toHaveBeenCalledTimes(1)
  })

  it('历史团队回放按轮次分开同序号分派，审批驳回和跳过不计为已汇报', async () => {
    const id = '527'
    api.runs.mockResolvedValue({ records: [{ id, teamId: '7', inputSummary: '分析', finalAnswer: '已完成', status: 'SUCCEEDED' }] })
    const step = (seq: number, node: string, round: number, data: object = {}) => ({
      event: 'STEP_END', node, data: { runId: id, seq, round, assignment: 1, agentName: '审核专家', status: 'SUCCESS', ...data }
    })
    api.steps.mockResolvedValue([
      step(1, 'supervisor', 1), step(2, 'expert_resume', 1, { approval: 'REJECTED' }),
      step(3, 'expert_report', 1), step(4, 'supervisor', 2), step(5, 'expert_decide', 2, { status: 'SKIPPED' }),
      step(6, 'expert_report', 2), step(7, 'expert_report', 3, { runId: 'other' })
    ])
    await enter('team:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    expect(api.steps).not.toHaveBeenCalled()
    expect(chat.get('.process-toggle').text()).toContain('团队协作')
    await chat.get('.process-toggle').trigger('click')
    await flushPromises()
    expect(chat.findAll('.round')).toHaveLength(2)
    expect(chat.findAll('.outcome').map(row => row.text())).toEqual(['审批驳回', '已跳过'])
    expect(chat.get('.process-toggle').text()).toContain('已汇报 0 / 2')
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('主管给出最终回答时区别工具失败、成员失败和超过轮次上限未执行的分派', async () => {
    api.stream.mockImplementation(async (_, send) => {
      const step = (seq: number, node: string, round: number, assignment?: number, status = 'SUCCESS') =>
        send({ event: node === 'expert_tools' ? 'TOOL_RESULT' : 'STEP_END', node,
          data: { runId, round, assignment, seq, status, agentName: '业务核验', toolTitle: '文档检索' } })
      step(1, 'supervisor', 1, 1)
      step(2, 'supervisor', 1, 2)
      step(3, 'expert_pool', 1)
      step(4, 'expert_tools', 1, 1, 'FAILED')
      step(5, 'expert_report', 1, 2, 'FAILED')
      step(6, 'expert_report', 1, 1)
      step(7, 'supervisor', 2, 1)
      step(8, 'supervisor', 2, undefined, 'SKIPPED')
      send({ event: 'FINAL', data: { runId, answer: '基于已有结果作答' } })
    })
    await enter('team:7')
    await sendQuestion()
    expect(chat.findAll('.outcome').map(row => row.text())).toEqual(['已汇报 · 工具失败', '执行失败', '已跳过'])
    expect(chat.findAll('.count').map(row => row.text())).toEqual(['已汇报 1 / 2', '已汇报 0 / 1'])
    expect(chat.findAll('.tool-card')).toHaveLength(1)
    expect(chat.text()).toContain('基于已有结果作答')
    expect(chat.find('.spinning').exists()).toBe(false)
  })

  it('同批等待依赖不计为审批，来源完成后更新等待列表，只按实际接收记录标明交接', async () => {
    const id = '501'
    const frame = (seq: number, node: string, assignment?: number, data = {}) => ({
      event: 'STEP_END', node, data: { runId: id, seq, round: 1, assignment, agentName: '成员' + assignment,
        status: 'SUCCESS', output: '秘密正文', ...data }
    })
    const dispatch = frame(1, 'supervisor', 1, { dependsOn: [2, 3], deliverable: '合并统计' })
    const receipt = frame(9, 'expert_handoff', 1, { dependsOn: [2, 3],
      sources: [{ round: 1, assignment: 2, summary: '秘密' }, { round: 1, assignment: 3 }] })
    api.stream.mockImplementation(async (_, send) => {
      send(dispatch)
      send(frame(2, 'supervisor', 2))
      send(frame(3, 'supervisor', 3))
      send(frame(4, 'expert_pool', undefined, { parallelism: 2, status: 'INTERRUPTED' }))
      send(frame(6, 'expert_approval', 3, { status: 'INTERRUPTED' }))
      send(frame(5, 'expert_report', 2, { delivered: true }))
      send({ event: 'APPROVAL_REQUIRED', data: { runId: id } })
    })
    await enter('team:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.get('.process-toggle').text()).toContain('1 项分派等待审批 · 1 项等待依赖')
    expect(chat.get('.limit').text()).toContain('并行上限 2')
    expect(chat.get('.dependency').text()).toBe('等待交付 #3')
    expect(chat.findAll('.outcome').map(el => el.text())).toEqual(['等待依赖', '已汇报', '等待审批'])
    const notify = (event: object) => api.listen.mock.calls[0][0]({
      type: 'AGENT_RUN_EVENT', relatedId: id, content: JSON.stringify(event)
    })
    await notify(frame(7, 'expert_resume', 3, { approval: 'APPROVED' }))
    await notify(frame(8, 'expert_report', 3, { delivered: true }))
    expect(chat.find('.received').exists()).toBe(false)
    await notify(receipt)
    await notify(receipt)
    await notify(frame(10, 'expert_report', 1, { delivered: true }))
    expect(chat.get('.received').text()).toBe('接收自 第 1 轮 #2 成员2、第 1 轮 #3 成员3')
    expect(chat.text()).not.toMatch(/等待依赖|秘密/)
    expect(chat.findAll('.received')).toHaveLength(1)
  })

  it('一位必需来源失败、另一位等待审批时，反序分派的后续成员均标明阻塞', async () => {
    const id = '511'
    api.stream.mockImplementation(async (_, send) => {
      const frame = (seq: number, node: string, assignment: number, data = {}) =>
        send({ event: 'STEP_END', node, data: { runId: id, seq, round: 1, assignment, status: 'SUCCESS', ...data } })
      frame(1, 'supervisor', 1, { dependsOn: [2] })
      frame(2, 'supervisor', 2, { dependsOn: [3, 4] })
      frame(3, 'supervisor', 3)
      frame(4, 'supervisor', 4)
      frame(5, 'expert_approval', 3, { status: 'INTERRUPTED' })
      frame(6, 'expert_report', 4, { delivered: false })
      send({ event: 'APPROVAL_REQUIRED', data: { runId: id } })
    })
    await enter('team:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.get('.process-toggle').text()).toContain('1 项分派等待审批 · 2 项阻塞')
    expect(chat.findAll('.outcome').map(el => el.text())).toEqual(['已阻塞', '已阻塞', '等待审批', '未形成交付'])
    expect(chat.text()).not.toMatch(/等待交付|等待依赖/)
  })

  it('同轮失败阻塞下游，回看不接受未声明的同轮交接位置', async () => {
    api.runs.mockResolvedValue({ records: [{ id: runId, teamId: '7', status: 'SUCCEEDED', finalAnswer: '汇总' }] })
    const step = (seq: number, node: string, assignment: number, data = {}) => ({
      event: 'STEP_END', node, data: { runId, seq, round: 1, assignment, status: 'SUCCESS', ...data }
    })
    api.steps.mockResolvedValue([
      step(1, 'supervisor', 1, { dependsOn: [2] }), step(2, 'supervisor', 2),
      step(3, 'expert_report', 2, { delivered: false }),
      step(4, 'expert_handoff', 1, { status: 'SKIPPED', dependsOn: [2] }),
      step(5, 'expert_report', 1, { delivered: false }),
      step(6, 'supervisor', 3, { dependsOn: [3, 8] }),
      step(7, 'expert_handoff', 3, { dependsOn: [2], sources: [{ round: 1, assignment: 1 }] }),
      step(8, 'expert_handoff', 4, { dependsOn: [1, 3], sources: [{ round: 1, assignment: 1 }] }),
      step(9, 'expert_handoff', 5, { dependsOn: [3],
        sources: [{ round: 1, assignment: 3 }, { round: 1, assignment: 3 }] })
    ])
    await enter('team:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    await chat.get('.process-toggle').trigger('click')
    await flushPromises()
    expect(chat.get('.process-toggle').text()).toContain('1 项阻塞')
    expect(chat.get('.outcome').text()).toBe('已阻塞')
    expect(chat.get('.dependency').text()).toBe('依赖 #2')
    expect(chat.text()).not.toMatch(/接收自|等待交付|#8/)
  })

  it('团队回看关联指定上游坐标，只展示交付要求，不把未交付和未接收误标为成功', async () => {
    api.runs.mockResolvedValue({ records: [{ id: runId, teamId: '7', status: 'SUCCEEDED', finalAnswer: '完成' }] })
    const step = (seq: number, node: string, round: number, assignment: number, agentName: string, data = {}) => ({
      event: 'STEP_END', node, data: { runId, seq, round, assignment, status: 'SUCCESS', agentName, output: '秘密原文', ...data }
    })
    api.steps.mockResolvedValue([
      step(8, 'expert_report', 2, 2, '复核员', { delivered: false }),
      step(7, 'expert_handoff', 2, 2, '复核员', { status: 'SKIPPED', sources: [] }),
      step(6, 'expert_report', 2, 1, '汇总员', { delivered: true }),
      step(5, 'expert_handoff', 2, 1, '汇总员', { sources: [{ round: 1, assignment: 1, answer: '秘密正文' }] }),
      step(4, 'supervisor', 2, 2, '复核员', { deliverable: '复核时限' }),
      step(3, 'supervisor', 2, 1, '汇总员', { deliverable: '分级建议' }),
      step(2, 'expert_report', 1, 1, '统计员', { delivered: true }),
      step(1, 'supervisor', 1, 1, '统计员', { deliverable: '统计数量' })
    ])
    await enter('team:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    await chat.get('.process-toggle').trigger('click')
    await flushPromises()
    expect(chat.findAll('.deliverable').map(item => item.text())).toEqual(['统计数量', '分级建议', '复核时限'])
    expect(chat.findAll('.received').map(item => item.text())).toEqual(['接收自 第 1 轮 #1 统计员'])
    expect(chat.get('.process-toggle').text()).toContain('已汇报 2 / 3')
    expect(chat.text()).toContain('前置交付缺失或当前无权接收')
    expect(chat.text()).not.toContain('秘密')
  })

  it('团队同名工具乱序上报时按序号合并，迟到事件和最终回答不掩盖失败', async () => {
    let push!: (event: unknown) => void
    let close!: () => void
    api.stream.mockImplementation((_, send) => new Promise<void>(resolve => { push = send; close = resolve }))
    await enter('team:7')
    vi.useFakeTimers()
    await sendQuestion()
    const runId = '9007199254740993'
    const frame = (event: string, seq: number, data: object = {}) => push({
      event, name: 'document_search', node: 'expert_tools', data: { runId, seq, ...data }
    })
    frame('TOOL_CALL', 3, { agentName: '乙', args: '秘密参数' })
    frame('TOOL_CALL', 2, { agentName: '甲' })
    frame('TOOL_CALL', 4, { runId: '9007199254740994', agentName: '其他运行' })
    frame('THOUGHT', 2, { delta: '秘密决策' })
    frame('TOOL_RESULT', 3, { status: 'SUCCESS', durationMs: 121, matchCount: 2, output: '秘密正文' })
    frame('TOOL_RESULT', 3, { status: 'SUCCESS', matchCount: 9 })
    frame('TOOL_CALL', 3)
    await vi.advanceTimersByTimeAsync(2100)
    const cards = chat.findAll('.tool-card')
    expect(cards).toHaveLength(2)
    expect(cards[0].text()).toContain('甲')
    expect(cards[0].text()).toContain('已等待 2 秒')
    expect(cards[1].text()).toContain('乙')
    expect(cards[1].text()).toContain('命中 2 篇文档')
    frame('TOOL_RESULT', 2, { status: 'FAILED', error: '秘密异常', durationMs: 2110 })
    frame('STEP_END', 4, { status: 'SUCCESS' })
    push({ event: 'FINAL', data: { runId, answer: '部分成功' } })
    close()
    await flushPromises()
    expect(chat.findAll('.step-title')).toHaveLength(2)
    expect(chat.text()).toContain('1 个步骤失败')
    expect(chat.text()).not.toMatch(/秘密|已等待|其他运行/)
    expect(chat.findAll('.spinning')).toHaveLength(0)
    expect(api.run).not.toHaveBeenCalled()
  })

  it('连接中断后按原运行只读补齐，成功折叠，展开不重新提交', async () => {
    const runId = '821'
    api.stream.mockImplementation(async (_, send, error) => {
      send({ event: 'TOOL_CALL', name: 'http_fetch', data: { runId, seq: 1 } })
      error('连接已断开')
    })
    api.run.mockResolvedValue({ id: runId, status: 'SUCCEEDED', finalAnswer: '已完成' })
    api.steps.mockResolvedValue([
      { event: 'TOOL_RESULT', name: 'http_fetch', data: { runId, seq: 1, status: 'SUCCESS', textLength: 301 } }
    ])
    await enter('agent:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.text()).toContain('正在同步执行记录')
    await vi.advanceTimersByTimeAsync(6000)
    expect(chat.get('.process-toggle').attributes('aria-expanded')).toBe('false')
    await chat.get('.process-toggle').trigger('click')
    expect(chat.get('.tool-card').text()).toContain('读取 301 个字符')
    expect(api.stream).toHaveBeenCalledTimes(1)
    expect(api.run.mock.calls).toEqual([[runId, true]])
    expect(api.steps.mock.calls).toEqual([[runId]])
  })

  it('没有运行编号不猜测补录，连续读取失败也不会重复发送问题', async () => {
    api.stream.mockResolvedValueOnce(undefined).mockImplementationOnce(async (_, send) => {
      send({ event: 'STEP_START', name: '工具决策', data: { runId: '832', seq: 1 } })
    })
    api.run.mockRejectedValue(new Error('服务不可用'))
    await enter('agent:7')
    vi.useFakeTimers()
    await sendQuestion()
    expect(chat.text()).toContain('暂时无法确认执行结果')
    expect(api.run).not.toHaveBeenCalled()
    await sendQuestion()
    await vi.advanceTimersByTimeAsync(18000)
    expect(chat.findAll('.waiting')).toHaveLength(2)
    expect(api.stream).toHaveBeenCalledTimes(2)
    expect(api.run).toHaveBeenCalledTimes(3)
    expect(api.steps).not.toHaveBeenCalled()
    // 只有第二条取得了运行号，恢复网络后只读补查，禁止把失联当作可重试的失败。
    expect(button('核对并重试')).toBeUndefined()
    api.run.mockResolvedValueOnce({ id: '832', status: 'FAILED', chatIssue: 'UNCERTAIN' })
    api.steps.mockResolvedValueOnce([])
    await button('同步原运行').trigger('click')
    await vi.advanceTimersByTimeAsync(5)
    expect(api.run).toHaveBeenLastCalledWith('832', true)
    expect(api.stream).toHaveBeenCalledTimes(2)
    expect(chat.text()).toContain('无法确认工具是否已执行')
    expect(button('核对并重试')).toBeUndefined()
  })

  it('审批恢复推送在同一张 MCP 卡片更新阶段，补读不重复展示', async () => {
    const runId = '854'
    api.stream.mockImplementation(async (_, send) => send({ event: 'APPROVAL_REQUIRED', data: { runId } }))
    const data = { runId, seq: 2, serviceCode: 'GITHUB_ISSUES', toolTitle: 'Issue 详情' }
    const result = { event: 'TOOL_RESULT', data: { ...data, status: 'SUCCESS', durationMs: 2310 } }
    api.steps.mockResolvedValue([result])
    await enter('agent:7')
    vi.useFakeTimers()
    await sendQuestion()
    const notify = (frame: object) => api.listen.mock.calls[0][0]({
      type: 'AGENT_RUN_EVENT', relatedId: runId, content: JSON.stringify(frame)
    })
    await notify({ event: 'TOOL_CALL', data })
    await notify({ event: 'TOOL_PROGRESS', data: { ...data, phase: '调用前仓库核验' } })
    expect(chat.get('.tool-card').text()).toContain('调用前仓库核验')
    await notify(result)
    await notify({ event: 'FINAL', data: { runId, answer: '已完成' } })
    await vi.advanceTimersByTimeAsync(3100)
    await chat.get('.process-toggle').trigger('click')
    expect(chat.findAll('.tool-card')).toHaveLength(1)
    expect(chat.get('.tool-card').text()).toContain('2.31 秒')
    expect(api.steps.mock.calls).toEqual([[runId]])
    expect(api.run).not.toHaveBeenCalled()
  })

  it('已收到部分文字时发生错误，保留已有回答并明确标记未完成', async () => {
    api.stream.mockImplementation(async (_, send) => {
      send({ event: 'CONTENT', data: { delta: '部分回答' } })
      send({ event: 'ERROR', data: { runId: '837', message: '内部异常' } })
    })
    await enter('agent:7')
    await sendQuestion()
    expect(chat.get('.process-toggle').text()).toContain('本轮未能完成')
    expect(chat.text()).toContain('部分回答')
    expect(chat.text()).not.toContain('内部异常')
    expect(api.run).not.toHaveBeenCalled()
  })

  it('展开旧待办过程中审批完成，补齐终态并保留用户展开选择', async () => {
    const runId = '892'
    api.runs.mockResolvedValue({ records: [{ id: runId, status: 'WAITING_APPROVAL' }] })
    let finish!: (value: unknown) => void
    api.steps.mockReturnValueOnce(new Promise(resolve => { finish = resolve })).mockResolvedValueOnce([
      { event: 'TOOL_RESULT', name: 'sql_query', data: { runId, seq: 2, status: 'SUCCESS', rowCount: 0 } }
    ])
    api.run.mockResolvedValue({ id: runId, status: 'SUCCEEDED', finalAnswer: '没有记录' })
    await enter('agent:7')
    vi.useFakeTimers()
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    await chat.get('.process-toggle').trigger('click')
    await vi.advanceTimersByTimeAsync(3000)
    finish([{ event: 'STEP_END', node: 'approval', data: { runId, seq: 1, status: 'INTERRUPTED' } }])
    await flushPromises()
    expect(chat.get('.tool-card').text()).toContain('返回 0 行数据')
    expect(chat.text()).toContain('没有记录')
    expect(chat.text()).not.toContain('已生成待办')
    expect(api.steps.mock.calls).toEqual([[runId], [runId]])
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('历史按需读取，失败只重读步骤，切换租户后丢弃迟到的响应', async () => {
    const runId = '874'
    api.runs.mockResolvedValue({ records: [{ id: runId, status: 'SUCCEEDED', finalAnswer: '答复' }] })
    let finish!: (value: unknown) => void
    api.steps.mockRejectedValueOnce(new Error('临时错误')).mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await enter('agent:7')
    await chat.get('.history-stub').trigger('click')
    await flushPromises()
    expect(api.steps).not.toHaveBeenCalled()
    await chat.get('.process-toggle').trigger('click')
    await flushPromises()
    await chat.get('.process-body .el-button').trigger('click')
    expect(api.steps.mock.calls).toEqual([[runId], [runId]])
    store.tenantId = 8
    finish([{ event: 'TOOL_RESULT', name: 'my_todos', data: { runId, seq: 1, status: 'SUCCESS' } }])
    await flushPromises()
    expect(chat.find('.agent-timeline').exists()).toBe(false)
    expect(api.stream).not.toHaveBeenCalled()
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

  it('个人默认目标服从显式应用入口，默认目标失权时阻止创建和发送', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:model:query')
    const router = await enter('agent:7')
    expect(chat.get('.chat-title').text()).toBe('分析助手')
    expect(api.setting).not.toHaveBeenCalled()
    await router.push(prepareStart('7/71'))
    await flushPromises()
    expect(chat.get('.chat-title').text()).toBe('团队：分析助手')
    api.setting.mockResolvedValue({ ...profile, unavailable: true, targetKey: null })
    await chat.get('textarea').setValue('保留我的问题')
    await chat.get('.composer-actions .el-button--primary').trigger('click')
    await flushPromises()
    expect(chat.text()).toContain('请重新选择')
    expect((chat.get('textarea').element as HTMLTextAreaElement).value).toBe('保留我的问题')
    expect(api.create).not.toHaveBeenCalled()
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('团队方法只传一次选择，提取步骤不进原问题，点击本轮参考发送运行号', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:experience:submit')
    api.stream.mockImplementation(async (_, send) => send({ event: 'FINAL', data: { runId: '829', answer: '完成' } }))
    api.turn.mockResolvedValue({ memories: [], method: null })
    await enter(undefined, prepareStart('7/71', choice))
    expect(chat.text()).toContain('汇总方法')
    expect(api.create).not.toHaveBeenCalled()
    for (const question of ['问题一', '问题二']) {
      await chat.get('textarea').setValue(question)
      await chat.get('.composer-actions .el-button--primary').trigger('click')
      await flushPromises()
    }
    expect(api.stream.mock.calls[0][0]).toMatchObject({ teamCode: 'same', content: '问题一', personalMethod: choice })
    expect(api.stream.mock.calls[1][0].personalMethod).toBeUndefined()
    await chat.get('.answer-actions button').trigger('click')
    await flushPromises()
    expect(api.turn).toHaveBeenCalledWith({ runId: '829' })
  })

  it('普通模型允许发送前移除方法，普通提问内容保持原样', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:experience:submit', 'ai:model:query')
    api.setting.mockResolvedValue({ ...profile, targetKey: 'model:3', targets: [{ key: 'model:3' }] })
    await enter(undefined, prepareStart('7/71', choice))
    await chat.get('.selected-method button').trigger('click')
    await chat.get('.chat-empty button').trigger('click')
    await flushPromises()
    expect(api.create).toHaveBeenCalledWith(expect.objectContaining({ modelId: 3 }))
    await chat.get('textarea').setValue('原样提问')
    await chat.get('.composer-actions .el-button--primary').trigger('click')
    await flushPromises()
    expect(api.post.mock.calls[0][1]).toEqual({ conversationId: 71, content: '原样提问' })
  })

  it('普通对话仅发送方法编号与重置版本，回复按消息主键查看本轮参考', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:experience:submit', 'ai:model:query')
    api.setting.mockResolvedValue({ ...profile, targetKey: 'model:3', targets: [{ key: 'model:3' }] })
    api.messages.mockResolvedValueOnce([]).mockResolvedValue([
      { id: '903', role: 'assistant', content: '答复', status: 1, createTime: 1700000000 }
    ])
    api.turn.mockResolvedValue({ memories: [], method: null })
    await enter(undefined, prepareStart('7/71', choice))
    await chat.get('.chat-empty button').trigger('click')
    await flushPromises()
    await chat.get('textarea').setValue('对比本周与上周')
    await chat.get('.composer-actions .el-button--primary').trigger('click')
    await flushPromises()
    expect(api.post.mock.calls[0][1]).toEqual({ conversationId: 71, content: '对比本周与上周', personalMethod: choice })
    expect(chat.find('.selected-method').exists()).toBe(false)
    await chat.get('.answer-actions button').trigger('click')
    await flushPromises()
    expect(api.turn).toHaveBeenCalledWith({ replyId: '903' })
  })

  it('直接进入对话遇到已停用的默认目标，不选其他模型或团队', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:model:query')
    api.setting.mockResolvedValue({ ...profile, unavailable: true, targetKey: null })
    await enter()
    expect(chat.text()).toContain('默认对话目标已停用')
    await chat.get('.chat-empty button').trigger('click')
    await flushPromises()
    expect(api.create).not.toHaveBeenCalled()
    expect(api.stream).not.toHaveBeenCalled()
  })

  it('另一页面重置后不使用旧方法，也不会自动发送剩余问题', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:experience:submit')
    await enter(undefined, prepareStart('7/71', choice))
    api.setting.mockResolvedValue({ ...profile, methodEpoch: 3 })
    await chat.get('textarea').setValue('核对')
    await chat.get('.composer-actions .el-button--primary').trigger('click')
    await flushPromises()
    expect(chat.find('.selected-method').exists()).toBe(false)
    expect(api.stream).not.toHaveBeenCalled()
    expect(api.create).not.toHaveBeenCalled()
  })

  it('等待创建会话时切换租户，不会沿用旧问题或方法', async () => {
    store.userInfo.permissions.push('ai:assistant:query', 'ai:experience:submit')
    let finish!: (value: unknown) => void
    api.create.mockReturnValue(new Promise(resolve => { finish = resolve }))
    await enter(undefined, prepareStart('7/71', choice))
    await chat.get('textarea').setValue('原租户内容')
    await chat.get('.composer-actions .el-button--primary').trigger('click')
    await flushPromises()
    store.tenantId = 8
    finish({ id: 1 })
    await flushPromises()
    expect(api.stream).not.toHaveBeenCalled()
    expect(chat.text()).not.toContain('原租户内容')
    expect(chat.find('.selected-method').exists()).toBe(false)
  })
})
