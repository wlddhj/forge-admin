import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { defineComponent, nextTick, reactive, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TaskCenterPage, TaskRow } from '@/api/ai/taskCenter'
import { taskResultPath, useTaskResult } from '@/composables/useTaskResult'
import TaskCenter from '../index.vue'
import TaskActions from '../components/TaskActions.vue'
import { actor, elapsed, progress } from '../presentation'

const api = vi.hoisted(() => ({ list: vi.fn(), get: vi.fn(), draft: vi.fn() }))
const user = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: ['ai:task-center:query', 'ai:agent:query'] } })
vi.mock('@/api/ai/taskCenter', () => ({ taskCenterApi: api }))
vi.mock('@/api/ai/agentTask', () => ({ agentTaskApi: api }))
vi.mock('@/api/ai/bot', () => ({ botApi: api }))
vi.mock('@/stores/user', () => ({ useUserStore: () => user }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(true), loadIfNeeded: async () => {} })
}))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(false) }) }))
vi.mock('@/composables/useTableHeight', () => ({ useTableHeight: () => ({ tableHeight: ref(480) }) }))
vi.mock('@/composables/useDict', () => ({
  useDict: () => ({ dictData: ref([{ dictValue: 'BOT', dictLabel: 'BOT 巡检' }]), getDictLabel: String })
}))
vi.mock('../../agent/run/components/RunDetailDrawer.vue', () => ({ default: { template: '<div />' } }))

const table = {
  props: { data: { type: Array, required: true } }, methods: { connect() {}, clearCurrentRow() {} },
  template: '<div><p v-for="r in data" :key="r.key">{{ r.key }} {{ r.title }}</p><slot v-if="!data.length" name="empty"/></div>'
}
const resultHost = (read: () => Promise<string>) => defineComponent({
  setup: () => useTaskResult('contract-review', read),
  template: '<div v-if="visible">{{ result.data }}</div>'
})
const routerForTest = () => createRouter({
  history: createMemoryHistory(),
  routes: ['/ai/task-center','/my/agent-todos','/contract/contract'].map(path => ({ path, component: { template: '<div/>' } }))
})
const row = (source: TaskRow['source'], title: string): TaskRow => ({
  source, recordId: 1, title, state: 'SUCCEEDED', createdAt: 1797472800
})
const data = (): TaskCenterPage => ({
  records: [row('JOB','同号调度'), row('BOT','同号岗位')],
  counts: { mine: 1, scheduled: 2, pending: 3, running: 0, completed: 2, failed: 0 },
  total: 2
})
let wrapper: VueWrapper
async function openCenter(path = '/ai/task-center') {
  const router = routerForTest()
  await router.push(path)
  wrapper = mount(TaskCenter, { global: {
    plugins: [router, ElementPlus],
    stubs: { VxeTable: table, VxeColumn: true, VxeToolbar: true, VxeButton: true, TablePagination: true, ElDatePicker: true }
  } })
  await flushPromises()
}
beforeEach(() => {
  vi.resetAllMocks()
  user.tenantId = 7
  user.userInfo = { userId: 71, permissions: ['ai:task-center:query', 'ai:agent:query'] }
  api.list.mockResolvedValue(data())
})
afterEach(() => {
  wrapper?.unmount()
  ElMessage.closeAll()
})

describe('任务中心视图', () => {
  it('自动化中心只预选定时执行记录，忽略外部传入的来源与编号', async () => {
    await openCenter('/ai/task-center?view=SCHEDULED&source=BOT&id=9')
    expect(api.list.mock.lastCall?.[0]).toEqual({ view: 'SCHEDULED', pageNum: 1, pageSize: 20 })
  })

  it('来源与编号共同构成行标识，角标取同次查询，切换视图从第一页开始', async () => {
    await openCenter()
    await wrapper.get('.views button:last-child').trigger('click')
    await flushPromises()
    expect(api.list.mock.lastCall?.[0]).toMatchObject({ view: 'SCHEDULED', pageNum: 1 })
    expect(wrapper.text()).toContain('7:JOB:1 同号调度')
    expect(wrapper.text()).toContain('7:BOT:1 同号岗位')
    expect(wrapper.get('.views button:nth-child(2) span').text()).toBe('3')
    await wrapper.findAllComponents({ name: 'ElSelect' })[0].vm.$emit('update:modelValue', 'BOT')
    await wrapper.get('form').trigger('submit')
    expect(api.list.mock.lastCall?.[0]).toMatchObject({ view: 'SCHEDULED', source: 'BOT', pageNum: 1 })
    expect(api.list.mock.lastCall?.[0]).not.toHaveProperty('tenantId')
  })

  it('切换租户和账户立即清空，忽略上一个身份晚到的响应', async () => {
    await openCenter()
    let complete!: (value: TaskCenterPage) => void
    api.list.mockReturnValueOnce(new Promise(resolve => { complete = resolve }))
    await wrapper.get('.views button:nth-child(2)').trigger('click')
    const old = api.list.mock.lastCall?.[1]
    user.tenantId = 0
    await nextTick()
    expect(old.aborted).toBe(true)
    expect(wrapper.text()).toContain('请先切换到具体租户')
    api.list.mockResolvedValue({ ...data(), records: [], total: 0 })
    user.userInfo.userId = 72
    user.tenantId = 8
    complete(data())
    await flushPromises()
    expect(wrapper.text()).not.toContain('同号岗位')
    expect(api.list.mock.lastCall?.[0].view).toBe('MINE')
  })

  it('加载失败清除旧数量并提供手动重载', async () => {
    api.list.mockRejectedValueOnce(new Error())
    await openCenter()
    expect(wrapper.get('.views span').text()).toBe('—')
    await wrapper.get('.el-empty button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.views span').text()).toBe('1')
  })

  it('不推算未知进度，结束后耗时固定，人工触发也不更改租户执行身份', () => {
    const job = row('JOB', '定时')
    expect(actor(job.source)).toBe('无登录用户')
    expect(actor('BOT')).toBe('本人负责')
    expect(progress(job)).toBeUndefined()
    expect(progress({ ...job, completed: 1, total: 4 })).toBe(25)
    expect(elapsed(job, Date.now())).toBe('—')
    expect(elapsed({ ...job, finishedAt: job.createdAt + 73 }, Date.now())).toBe('1 分 13 秒')
  })
})

describe('结果与办理入口', () => {
  it('没有运行权限或岗位执行权限时不能打开明细和草稿', async () => {
    const router = routerForTest()
    await router.push('/ai/task-center')
    user.userInfo.permissions = ['ai:task-center:query','ai:bot:query']
    const bot = { ...row('BOT','岗位'), capabilities: { serviceIdentity: false, reportable: true }, targetId: 8, runId: 17 }
    wrapper = mount(TaskActions, { props: { row: bot }, global: { plugins: [router, ElementPlus] } })
    expect(wrapper.text()).toBe('仅摘要')
    user.userInfo.permissions.push('ai:bot:run')
    await nextTick()
    expect(wrapper.text()).toBe('仅摘要')
    user.userInfo.permissions.push('ai:agent:run')
    await nextTick()
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('draft')?.[0]).toEqual([bot])
    expect(wrapper.emitted('run')).toBeUndefined()
  })

  it('GitHub 岗位结果需保留服务身份与调用权限，详情复核不通过时隐藏', async () => {
    const router = routerForTest()
    await router.push('/ai/task-center')
    user.userInfo.permissions = ['ai:task-center:query', 'ai:bot:query', 'ai:bot:run', 'ai:agent:run']
    const bot = { ...row('BOT', '自定义名称'), taskType: 'new-mcp-patrol',
      capabilities: { serviceIdentity: true, reportable: false }, targetId: 8 }
    wrapper = mount(TaskActions, { props: { row: bot }, global: { plugins: [router, ElementPlus] } })
    expect(wrapper.text()).toBe('仅摘要')
    user.userInfo.permissions.push('ai:bot:identity', 'ai:mcp:query', 'ai:mcp:manage', 'ai:mcp:debug')
    await nextTick()
    expect(wrapper.text()).toBe('查看结果')
    await wrapper.setProps({ detail: {
      row: bot, cursor: '', reset: false, truncated: false, events: [], attempts: [], runIds: [],
      actions: { draft: false, cancel: false, retry: false }
    } })
    expect(wrapper.text()).toBe('仅摘要')
  })

  it('待办只带原编号回办理页，未知类型和未部署业务页面没有结果链接', async () => {
    const router = routerForTest()
    await router.push('/ai/task-center')
    wrapper = mount(TaskActions, { props: { row: row('TODO','审批') }, global: { plugins: [router, ElementPlus] } })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/my/agent-todos?todoId=1')
    expect(taskResultPath('__proto__')).toBeUndefined()
    expect(taskResultPath('/system/user')).toBeUndefined()
    await wrapper.setProps({ row: { ...row('TASK','诊断'), taskType: 'workflow-batch-diagnosis' } })
    expect(wrapper.text()).toBe('仅摘要')
  })

  it('超出最近列表的任务按精确编号核验并消费一次，不更改页面其他参数', async () => {
    const id = '9007199254740993'
    const router = routerForTest()
    await router.push('/contract/contract?filter=active&aiTask=' + id)
    api.get.mockResolvedValue({ id, type: 'contract-review', status: 'SUCCEEDED' })
    const read = vi.fn().mockResolvedValue('本人报告')
    wrapper = mount(resultHost(read), { global: { plugins: [router] } })
    await flushPromises()
    expect(api.get.mock.calls[0].slice(0,2)).toEqual([id,'contract-review'])
    expect(router.currentRoute.value.query).toEqual({ filter: 'active' })
    expect(wrapper.text()).toBe('本人报告')
    expect(read).toHaveBeenCalledTimes(1)
    user.tenantId = 8
    await nextTick()
    expect(wrapper.text()).toBe('')
  })

  it('来源类型不匹配时不读取结果', async () => {
    const router = routerForTest()
    await router.push('/contract/contract?aiTask=2')
    api.get.mockResolvedValue({ id: 2, type: 'workflow-batch-diagnosis', status: 'SUCCEEDED' })
    const read = vi.fn()
    wrapper = mount(resultHost(read), { global: { plugins: [router] } })
    await flushPromises()
    expect(read).not.toHaveBeenCalled()
  })
})
