import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AutomationPage, AutomationRow } from '@/api/ai/automationCenter'
import type { MenuTree } from '@/types/system'
import { automationMenus } from '@/utils/automationMenu'
import { submitPlan } from '../planCommands'
import AutomationCenter from '../index.vue'
import AutomationCreateDialog from '../components/AutomationCreateDialog.vue'
import PlanActions from '../components/PlanActions.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), settings: vi.fn(), submit: vi.fn(), remove: vi.fn(), changeStatus: vi.fn(),
  trial: vi.fn(), toggle: vi.fn(), templates: vi.fn(), open: vi.fn()
}))
const agentRights = ['ai:agent:job:list', 'ai:agent:query', 'ai:agent:job:config', 'ai:agent:job:run']
const all = ['ai:automation:query', 'ai:bot:query', 'ai:bot:edit', 'ai:team:query', ...agentRights]
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: all } })
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/api/ai/automationCenter', () => ({ automationApi: api }))
vi.mock('@/api/ai/agent', () => ({ agentJobApi: api }))
vi.mock('@/api/ai/bot', () => ({ botApi: api }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(false) }) }))
vi.mock('@/composables/useTableHeight', () => ({ useTableHeight: () => ({ tableHeight: ref(420) }) }))
vi.mock('@/composables/useDict', () => ({
  useDict: () => ({ dictData: ref(['AGENT', 'TEAM', 'BOT'].map(dictValue => ({ dictValue, dictLabel: dictValue }))) })
}))
vi.mock('../../agent/job/components/AgentJobForm.vue', () => ({
  default: { template: '<div/>', setup: () => ({ open: api.open }) }
}))
vi.mock('../../agent/run/components/RunDetailDrawer.vue', () => ({ default: { template: '<div/>' } }))
vi.mock('../../bot/components/BotFormDialog.vue', () => ({
  default: { props: ['preset', 'modelValue'], template: '<p v-if="modelValue">预选 {{preset.code}}</p>' }
}))
vi.mock('../../components/ExecutionHistoryDrawer.vue', () => ({ default: { template: '<div/>' } }))

const id = '9007199254740999'
const job: AutomationRow = { kind: 'AGENT', updatedAt: 1797472800, bot: null,
  job: { id, jobName: '定时任务一', agentCode: 'test', cronExpression: '0 0 9 * * ?', status: 1, lastRunId: null } }
const bot: AutomationRow = { kind: 'BOT', updatedAt: 1797472800, job: null,
  bot: { id, botName: '岗位一', templateCode: 'demo', templateName: '巡检', state: 'PAUSED', firstTime: '09:00',
    intervalHours: 24, revision: 6, dailyLimit: 2, occupied: 1, quietStart: null, quietEnd: null, nextFireTime: null,
    ownerName: '本人', capabilities: { reportable: false, serviceIdentity: false } } }
const data: AutomationPage = { list: [job, bot], counts: { AGENT: '1', BOT: '1' }, total: '2' }
const table = {
  props: ['data'], methods: { connect() {}, clearCurrentRow() {} },
  template: '<div><p v-for="r in data" :key="r.key">{{ r.key }} {{ r.name }}</p><slot v-if="!data.length" name="empty"/></div>'
}
const shell = { props: ['modelValue'], template: '<div v-if="modelValue"><slot/></div>' }
let wrapper: VueWrapper
async function mountCenter() {
  wrapper = mount(AutomationCenter, { global: {
    plugins: [ElementPlus], stubs: { VxeTable: table, VxeColumn: true, VxeToolbar: { template: '<div><slot name="buttons"/></div>' },
      VxeButton: true, TablePagination: true, ElDialog: shell, RouterLink: true }
  } })
  await flushPromises()
}
beforeEach(() => {
  vi.resetAllMocks()
  user.tenantId = 7
  user.userInfo.permissions = [...all]
  api.list.mockResolvedValue(data)
  api.templates.mockResolvedValue([{ code: 'demo', name: '示例巡检', capabilities: bot.bot?.capabilities }])
})
afterEach(() => {
  wrapper?.unmount()
  vi.restoreAllMocks()
  ElMessage.closeAll()
})

describe('AI 自动化中心', () => {
  it('同号计划使用独立行键，类型数量来自查询，搜索与翻页忽略过期结果', async () => {
    await mountCenter()
    expect(wrapper.text()).toContain('AGENT-' + id + ' 定时任务一')
    expect(wrapper.text()).toContain('BOT-' + id + ' 岗位一')
    expect(wrapper.get('nav span').text()).toBe('2')
    let late!: (data: AutomationPage) => void
    api.list.mockImplementationOnce(() => new Promise(resolve => { late = resolve }))
    await wrapper.get('nav button:nth-child(2)').trigger('click')
    const signal = api.list.mock.lastCall?.[1]
    api.list.mockResolvedValueOnce({ ...data, list: [bot], total: 1 })
    await wrapper.get('nav button:last-child').trigger('click')
    expect(api.list.mock.lastCall?.[0]).toMatchObject({ kind: 'BOT', pageNum: 1, pageSize: 20 })
    expect(signal.aborted).toBe(true)
    late(data)
    await flushPromises()
    expect(wrapper.text()).not.toContain('定时任务一')
    await wrapper.get('input[aria-label="计划名称"]').setValue(' 巡检 ')
    await wrapper.get('form').trigger('submit')
    expect(api.list.mock.lastCall?.[0]).toMatchObject({ keyword: '巡检', kind: 'BOT' })
  })

  it('创建向导分别预选团队和本人模板，未确认时不启动任何任务', async () => {
    await mountCenter()
    await wrapper.get('.commands button').trigger('click')
    await flushPromises()
    await wrapper.getComponent(AutomationCreateDialog).findAll('.choice')[1].trigger('click')
    expect(api.open).toHaveBeenCalledWith('create', undefined, 'team')
    await wrapper.findAll('.commands button')[1].trigger('click')
    await flushPromises()
    await wrapper.get('.choice').trigger('click')
    expect(wrapper.text()).toContain('预选 demo')
    expect(api.submit).not.toHaveBeenCalled()
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('保留旧草稿权限的用户也只能从后端已部署模板预选岗位', async () => {
    user.userInfo.permissions = [...all, 'ai:bot-template:query', 'ai:bot-template:edit']
    api.templates.mockResolvedValue([
      { code: 'local', name: '流程积压巡检', capabilities: bot.bot?.capabilities },
      { code: 'github', name: 'GitHub 项目巡检', capabilities: { serviceIdentity: true, reportable: false } }
    ])
    await mountCenter()
    await wrapper.findAll('.commands button')[1].trigger('click')
    await flushPromises()
    const dialog = wrapper.getComponent(AutomationCreateDialog)
    expect(dialog.findAll('.choice strong').map(item => item.text())).toEqual(['流程积压巡检', 'GitHub 项目巡检'])
    expect(dialog.text()).not.toMatch(/新建模板|租户草稿|复制为草稿/)
    await dialog.findAll('.choice')[1].trigger('click')
    expect(wrapper.text()).toContain('预选 github')
    expect(api.trial).not.toHaveBeenCalled()
  })

  it('无岗位权限不加载模板，失去租户或来源权限时清空列表', async () => {
    user.userInfo.permissions = ['ai:automation:query', ...agentRights]
    api.list.mockResolvedValue({ list: [job], total: 1, counts: { AGENT: 1 } })
    await mountCenter()
    await wrapper.get('.commands button').trigger('click')
    expect(api.templates).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('岗位模板')
    expect(wrapper.findAll('.choice')).toHaveLength(1)
    user.tenantId = 0
    await flushPromises()
    expect(wrapper.text()).toContain('请先切换')
    user.userInfo.permissions = ['ai:automation:query']
    user.tenantId = 8
    await flushPromises()
    expect(wrapper.text()).toContain('暂无可管理')
    expect(api.list).toHaveBeenCalledTimes(1)
  })

  it('切到同样有权的另一个租户后，迟到的计划、计数和模板不再显示', async () => {
    let oldPage!: (data: AutomationPage) => void
    let oldTemplates!: (list: unknown[]) => void
    api.list.mockImplementationOnce(() => new Promise(resolve => { oldPage = resolve }))
    api.templates.mockImplementationOnce(() => new Promise(resolve => { oldTemplates = resolve }))
    await mountCenter()
    const signal = api.list.mock.lastCall?.[1]
    await wrapper.get('.commands button').trigger('click')
    expect(api.templates).toHaveBeenCalledTimes(1)
    api.list.mockResolvedValueOnce({ list: [], total: 0, counts: {} })
    user.tenantId = 8
    await flushPromises()
    expect(signal.aborted).toBe(true)
    oldPage(data)
    oldTemplates([{ code: 'demo', name: '旧租户模板', capabilities: bot.bot?.capabilities }])
    await flushPromises()
    expect(wrapper.get('nav span').text()).toBe('0')
    expect(wrapper.text()).not.toMatch(/岗位一|定时任务一|旧租户模板/)
    expect(wrapper.findAll('.choice')).toHaveLength(0)
    expect(api.settings).not.toHaveBeenCalled()
  })

  it('手动提交、启停和删除按来源路由，授权切换后禁止提交已过期的确认', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const session = new AbortController()
    await submitPlan(bot, 'run', session.signal)
    await submitPlan(job, 'run', session.signal)
    await submitPlan(bot, 'toggle', session.signal)
    await submitPlan(job, 'toggle', session.signal)
    expect(api.submit).toHaveBeenCalledWith(id)
    expect(api.trial).toHaveBeenCalledWith(bot.bot)
    expect(api.toggle).toHaveBeenCalledWith(bot.bot, true)
    expect(api.changeStatus).toHaveBeenCalledWith(id, 0)
    expect(await submitPlan(bot, 'remove', session.signal)).toBe(false)
    const pending = submitPlan(job, 'remove', session.signal)
    session.abort()
    expect(await pending).toBe(false)
    expect(api.remove).not.toHaveBeenCalled()
  })

  it('岗位操作不会混入任务删除，失去执行权时仅保留已授权的配置入口', async () => {
    wrapper = mount(PlanActions, { props: { row: bot, busy: false }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('编辑')
    expect(wrapper.text()).not.toMatch(/试跑|删除/)
    await wrapper.setProps({ row: job })
    expect(wrapper.text()).toContain('删除')
    user.userInfo.permissions = ['ai:agent:query']
    await flushPromises()
    expect(wrapper.text()).toBe('记录')
  })

  it('只折叠当前用户已获中心和对应来源授权的旧菜单，保留路由与原始菜单', () => {
    const children = [['automation-center', 'ai:automation:query'], ['agent/job', 'ai:agent:job:list'], ['bot', 'ai:bot:query']]
      .map(([key, permission]) => ({ visible: 1, routePath: '/ai/' + key, componentPath: '/views/ai/' + key + '/index', permission }))
    const tree = [{ routePath: '/ai/automation', children }] as MenuTree[]
    const visible = (rights: string[]) => automationMenus(tree, rights)[0].children?.map(c => c.visible)
    expect(visible(all)).toEqual([1, 0, 0])
    expect(visible(['ai:automation:query', 'ai:bot:query'])).toEqual([1, 1, 0])
    expect(visible(agentRights)).toEqual([1, 1, 1])
    expect(children.every(c => c.visible === 1)).toBe(true)
    children[0].visible = 0
    expect(visible(all)).toEqual([0, 1, 1])
  })
})
