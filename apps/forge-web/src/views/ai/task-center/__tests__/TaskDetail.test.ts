import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { effectScope, nextTick, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TaskDetail, TaskKey, TaskSubscription } from '@/api/ai/taskCenter'
import { mergeDetail, useTaskDetail } from '../useTaskDetail'
import TaskDetailDrawer from '../components/TaskDetailDrawer.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const api = vi.hoisted(() => ({
  detail: vi.fn(), follow: vi.fn(), close: vi.fn(), cancel: vi.fn(), retry: vi.fn(), retryBot: vi.fn()
}))
vi.mock('@/api/ai/taskCenter', () => ({ taskCenterApi: api }))
vi.mock('@/api/ai/agent', () => ({ agentJobApi: { retry: api.retry } }))
vi.mock('@/api/ai/agentTask', () => ({ agentTaskApi: api }))
vi.mock('@/api/ai/bot', () => ({ botApi: { retry: api.retryBot } }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => true }))
vi.mock('@/composables/useDict', () => ({ useDict: () => ({ getDictLabel: String }) }))

const accepted = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>
const key = (): TaskKey => ({ source: 'TASK', recordId: '9007199254740999' })
const frame = (seq: string, state = 'RUNNING', target = key()): TaskDetail => ({
  row: { ...target, title: '采购合同评审', state, createdAt: 1797472800 },
  cursor: seq + '.cursor', reset: false, truncated: false, runIds: [], attempts: [],
  events: [{ sequence: seq, kind: 'STATE', state, occurredAt: 1797472801 }],
  actions: { retry: state === 'FAILED', cancel: state === 'RUNNING', draft: false }
})
const stream = () => api.follow.mock.lastCall?.[2] as TaskSubscription
const watchDetail = async () => {
  const target = ref<TaskKey | undefined>(key())
  const changed = vi.fn()
  const task = scope.run(() => useTaskDetail(target, changed))!
  await flushPromises()
  return { target, changed, ...task }
}

let scope: ReturnType<typeof effectScope>
let wrapper: VueWrapper | undefined
beforeEach(() => {
  vi.resetAllMocks()
  scope = effectScope()
  api.detail.mockResolvedValue(frame('1'))
  api.follow.mockReturnValue(api.close)
})
afterEach(() => {
  scope.stop()
  wrapper?.unmount()
  wrapper = undefined
  vi.useRealTimers()
  vi.restoreAllMocks()
  ElMessage.closeAll()
})

describe('任务补读与订阅', () => {
  it('大序号按整数顺序去重，游标过期整体替换旧权限下的历史', () => {
    const later = frame('9007199254740993')
    const before = frame('9007199254740992')
    const merged = mergeDetail(mergeDetail(later, before), later)
    expect(merged.events.map(e => e.sequence)).toEqual(['9007199254740992','9007199254740993'])
    expect(mergeDetail(merged, { ...frame('2'), reset: true }).events).toEqual(frame('2').events)
  })

  it('断线后从末帧补读，重复事件不新增，收到终态停止重连并刷新列表', async () => {
    vi.useFakeTimers()
    const task = await watchDetail()
    const live = stream()
    live.update(frame('2'))
    live.update(frame('2'))
    expect(task.detail.value?.events).toHaveLength(2)
    live.end(true)
    expect(task.connection.value).toBe('retrying')
    api.detail.mockResolvedValue(frame('3', 'SUCCEEDED'))
    await vi.advanceTimersByTimeAsync(1000)
    expect(api.detail.mock.lastCall?.[1]).toBe('2.cursor')
    expect(task.detail.value?.events).toHaveLength(3)
    expect(task.active.value).toBe(false)
    expect(task.changed).toHaveBeenCalledTimes(1)
    live.update(frame('4'))
    expect(task.detail.value?.row.state).toBe('SUCCEEDED')
    expect(api.follow).toHaveBeenCalledTimes(1)
  })

  it('正常换连接和主动刷新复用游标，切换原编号丢弃迟到请求，撤权立即清空', async () => {
    vi.useFakeTimers()
    const task = await watchDetail()
    stream().end(false)
    await vi.advanceTimersByTimeAsync(300)
    expect(api.detail.mock.lastCall?.[1]).toBe('1.cursor')
    let late!: (value: TaskDetail) => void
    api.detail.mockReturnValueOnce(new Promise(resolve => { late = resolve }))
    task.refresh()
    const signal = api.detail.mock.lastCall?.[2]
    const other: TaskKey = { source: 'BOT', recordId: key().recordId }
    api.detail.mockResolvedValue(frame('3', 'RUNNING', other))
    task.target.value = other
    expect(signal.aborted).toBe(true)
    expect(task.detail.value).toBeUndefined()
    late(frame('4'))
    await flushPromises()
    expect(api.detail.mock.lastCall?.[1]).toBe('')
    expect(task.detail.value?.row.source).toBe('BOT')
    const current = stream()
    current.revoked()
    current.update(frame('5', 'RUNNING', other))
    current.end(true)
    await vi.advanceTimersByTimeAsync(9000)
    expect(task.detail.value).toBeUndefined()
    expect(task.connection.value).toBe('unavailable')
    expect(api.detail).toHaveBeenCalledTimes(4)
  })

  it('网络连续不可用时有限重连，允许手动恢复，离开页面后清理订阅', async () => {
    vi.useFakeTimers()
    const task = await watchDetail()
    api.detail.mockRejectedValue({ isAxiosError: true })
    stream().end(true)
    await vi.advanceTimersByTimeAsync(12000)
    expect(task.connection.value).toBe('offline')
    expect(api.detail).toHaveBeenCalledTimes(4)
    api.detail.mockResolvedValue(frame('2'))
    task.refresh()
    await flushPromises()
    expect(api.detail.mock.lastCall?.[1]).toBe('1.cursor')
    const current = stream()
    task.target.value = undefined
    current.update(frame('3'))
    expect(task.detail.value).toBeUndefined()
    expect(api.close).toHaveBeenCalledTimes(2)
  })
})

async function open(data: TaskDetail) {
  api.detail.mockResolvedValue(data)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: { template: '<div/>' } }] })
  wrapper = mount(TaskDetailDrawer, { props: { row: data.row, modelValue: true }, global: {
    plugins: [router, ElementPlus],
    stubs: { ElDrawer: { template: '<div><slot/><slot name="footer"/></div>' }, DictValue: true }
  } })
  await flushPromises()
  return wrapper
}

describe('详情动作', () => {
  it('总量未知只显示阶段，用户确认前已关闭的详情不能继续取消', async () => {
    const view = await open(frame('1'))
    expect(view.find('.is-loading').exists()).toBe(true)
    expect(view.find('.el-progress').exists()).toBe(false)
    let confirm!: (value: typeof accepted) => void
    vi.spyOn(ElMessageBox, 'confirm').mockReturnValue(new Promise(resolve => { confirm = resolve }))
    await view.get('button.el-button--danger').trigger('click')
    await view.setProps({ modelValue: false })
    confirm(accepted)
    await flushPromises()
    expect(api.cancel).not.toHaveBeenCalled()
  })

  it('取消使用原任务编号，重复点击只提交一次并刷新状态', async () => {
    const data = frame('1')
    Object.assign(data.row, { completed: 2, total: 4 })
    const view = await open(data)
    expect(view.find('.el-progress').exists()).toBe(true)
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(accepted)
    api.detail.mockResolvedValue(frame('2', 'CANCELLED'))
    const button = view.get('button.el-button--danger')
    await Promise.all([button.trigger('click'), button.trigger('click')])
    await flushPromises()
    expect(api.cancel).toHaveBeenCalledOnce()
    expect(api.cancel).toHaveBeenCalledWith(key().recordId)
    expect(view.text()).not.toContain('取消任务')
  })

  it.each(['BOT','JOB'] as const)('%s 调度重试沿用原来源与窗口，成功后定位新尝试', async source => {
    const data = frame('7', 'FAILED', { source, recordId: 55 })
    if (source === 'BOT') data.row.capabilities = { serviceIdentity: true, reportable: false }
    data.row.targetId = 11
    data.actions.revision = 4
    const view = await open(data)
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(accepted)
    api.retry.mockResolvedValue(56)
    api.retryBot.mockResolvedValue(56)
    api.detail.mockResolvedValue(frame('8', 'QUEUED', { source, recordId: 56 }))
    await view.get('button.el-button--primary').trigger('click')
    await flushPromises()
    expect(String(vi.mocked(ElMessageBox.confirm).mock.calls[0][0]).includes('MCP 额度')).toBe(source === 'BOT')
    if (source === 'BOT') expect(api.retryBot).toHaveBeenCalledWith({ id: 11, revision: 4 }, 55)
    else expect(api.retry).toHaveBeenCalledWith(11, 55)
    expect(api.detail.mock.lastCall?.slice(0,2)).toEqual([{ source, recordId: 56 }, ''])
    await nextTick()
    expect(view.text()).not.toContain('重试')
  })
})
