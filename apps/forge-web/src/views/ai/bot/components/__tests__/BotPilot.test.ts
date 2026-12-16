import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BotExecution, BotJob } from '@/api/ai/bot'
import BotActions from '../BotActions.vue'
import BotFormDialog from '../BotFormDialog.vue'
import ExecutionHistoryDrawer from '../../../components/ExecutionHistoryDrawer.vue'

const api = vi.hoisted(() => ({
  templates: vi.fn(), save: vi.fn(), history: vi.fn(), draft: vi.fn(),
  retry: vi.fn(), cancel: vi.fn(), hasPermission: vi.fn()
}))
vi.mock('@/api/ai/agent', () => ({ agentJobApi: {} }))
vi.mock('@/api/ai/bot', () => ({ botApi: api }))
vi.mock('@/directives/permission', () => ({ hasPermission: api.hasPermission }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ userInfo: { username: '本人' } }) }))
vi.mock('../../../agent/run/components/RunDetailDrawer.vue', () => ({ default: { template: '<span />' } }))

const job: BotJob = {
  id: '9007199254740999', botName: '上午巡检', templateCode: 'workflow-backlog-inspection',
  templateName: '流程积压巡检', state: 'PAUSED', ownerName: '本人', firstTime: '09:00',
  intervalHours: 24, quietStart: null, quietEnd: null, dailyLimit: 3,
  occupied: 1, revision: 4, nextFireTime: null
}
const event: BotExecution = {
  id: '9007199254740998', windowTime: 1797360000, createTime: 1797360001, finishTime: 1797360002,
  attemptNo: 1, retryable: false, triggerType: 'MANUAL', state: 'SUCCEEDED', budgetState: 'USED', dailyLimit: 3,
  runId: '9007199254740997', message: '已生成', revision: 4
}
const shell = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true, ElTimePicker: true }
}
const open = () => mount(ExecutionHistoryDrawer, { props: { modelValue: true, row: job }, global })
const click = (wrapper: VueWrapper, label: string) =>
  wrapper.findAll('button').find(b => b.text() === label)!.trigger('click')

describe('BOT 巡检', () => {
  beforeEach(() => {
    Object.values(api).forEach(fn => fn.mockReset())
    api.hasPermission.mockReturnValue(true)
    api.templates.mockResolvedValue([{ name: job.templateName, code: job.templateCode, toolName: '流程积压统计' }])
    api.history.mockResolvedValue({ list: [event], total: 1 })
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('新建岗位默认暂停，保存时不提交执行人或展示字段', async () => {
    const form = mount(BotFormDialog, { props: { modelValue: true }, global })
    await flushPromises()
    await click(form, '保存岗位')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(undefined, {
      botName: job.templateName, templateCode: job.templateCode, firstTime: '09:00', dailyLimit: 3,
      intervalHours: 24, revision: 0, quietStart: null, quietEnd: null
    })
    expect(form.emitted('success')).toHaveLength(1)
    form.unmount()
  })

  it('编辑拒绝相同静默端点，配置冲突不关闭弹窗', async () => {
    const form = mount(BotFormDialog, {
      props: { modelValue: true, row: { ...job, quietStart: '03:00', quietEnd: '03:00' } }, global
    })
    await flushPromises()
    await click(form, '保存岗位')
    await flushPromises()
    expect(api.save).not.toHaveBeenCalled()
    expect(form.text()).toContain('不同的静默时间')
    await form.setProps({ row: job })
    await flushPromises()
    api.save.mockRejectedValueOnce(new Error('冲突'))
    await click(form, '保存岗位')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(job.id, expect.objectContaining({ revision: 4 }))
    expect(form.emitted('success')).toBeUndefined()
    expect(form.text()).toContain('保存失败')
    form.unmount()
  })

  it('换岗后丢弃旧草稿，按原编号读取并转义不可信名称', async () => {
    let finish!: (result: string) => void
    api.draft.mockImplementationOnce(() => new Promise<string>(resolve => { finish = resolve }))
    const drawer = open()
    await flushPromises()
    expect(api.draft).not.toHaveBeenCalled()
    await click(drawer, '查看草稿')
    expect(api.draft).toHaveBeenCalledWith(job.id, event.id)
    await drawer.setProps({ row: { ...job, id: 22 } })
    finish('旧草稿')
    await flushPromises()
    expect(drawer.text()).not.toContain('旧草稿')
    api.draft.mockResolvedValueOnce('<img src=x> 流程')
    await click(drawer, '查看草稿')
    await flushPromises()
    expect(drawer.text()).toContain('<img src=x> 流程')
    expect(drawer.find('img').exists()).toBe(false)
    await click(drawer, '收起草稿')
    expect(drawer.find('.draft').exists()).toBe(false)
    drawer.unmount()
  })

  it('拒绝确认后不重试，确认后使用同一失败尝试和版本', async () => {
    api.history.mockResolvedValue({ list: [{ ...event, state: 'FAILED', retryable: true }], total: 1 })
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel')
      .mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    const drawer = open()
    await flushPromises()
    await click(drawer, '重试')
    await flushPromises()
    expect(api.retry).not.toHaveBeenCalled()
    await click(drawer, '重试')
    await flushPromises()
    expect(confirm).toHaveBeenCalledTimes(2)
    expect(api.retry).toHaveBeenCalledWith(job, event.id)
    drawer.unmount()
  })

  it('已有重试记录时，历史失败项不再显示重试入口', async () => {
    api.history.mockResolvedValue({ list: [{ ...event, state: 'FAILED', retryable: false }], total: 2 })
    const drawer = open()
    await flushPromises()
    expect(drawer.findAll('button').some(button => button.text().trim() === '重试')).toBe(false)
    drawer.unmount()
  })

  it('撤销执行权后保留暂停，禁止试跑和查阅草稿', async () => {
    api.hasPermission.mockImplementation((name: string) => name !== 'ai:agent:run')
    const actions = mount(BotActions, { props: { row: { ...job, state: 'ACTIVE' }, busy: false }, global })
    expect(actions.text()).toContain('暂停')
    expect(actions.text()).not.toContain('试跑')
    const drawer = open()
    await flushPromises()
    expect(drawer.text()).not.toContain('查看草稿')
    drawer.unmount()
    actions.unmount()
  })
})
