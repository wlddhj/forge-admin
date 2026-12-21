import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentJob } from '@/api/ai/agent'
import type { BotJob } from '@/api/ai/bot'
import ExecutionHistoryDrawer from '@/views/ai/components/ExecutionHistoryDrawer.vue'
import AgentJobForm from '../AgentJobForm.vue'

const jobs = vi.hoisted(() => ({
  history: vi.fn(), retry: vi.fn(), cancel: vi.fn(), update: vi.fn(), getAgentTeams: vi.fn(),
  getAgentConfigs: vi.fn(), hasPermission: vi.fn(), getAgentRun: vi.fn(), getAgentSteps: vi.fn()
}))
const bots = vi.hoisted(() => ({ history: vi.fn(), draft: vi.fn(), cancel: vi.fn(), retry: vi.fn() }))
vi.mock('@/api/ai/agent', () => ({ agentJobApi: jobs, getAgentConfigs: jobs.getAgentConfigs,
  getAgentRun: jobs.getAgentRun, getAgentSteps: jobs.getAgentSteps }))
vi.mock('@/api/ai/agentTeam', () => ({ getAgentTeams: jobs.getAgentTeams }))
vi.mock('@/api/ai/bot', () => ({ botApi: bots }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ userInfo: { permissions: [] } }) }))
vi.mock('@/directives/permission', () => ({ hasPermission: jobs.hasPermission }))
vi.mock('@/views/ai/agent/run/components/AgentCitations.vue', () => ({ default: { template: '<span />' } }))

const job: AgentJob = {
  id: '9007199254740999', jobName: '团队日报', agentCode: null, teamCode: 'daily', sysJobId: 8,
  inputTemplate: '整理 {date}', cronExpression: '0 0 9 * * ?', status: 1, lastRunId: null, createTime: '', updateTime: ''
}
const bot: BotJob = {
  capabilities: { serviceIdentity: false, reportable: true },
  id: job.id, botName: '巡检岗位', templateCode: 'workflow-backlog-inspection', templateName: '巡检',
  ownerName: '本人', state: 'PAUSED', occupied: 1, dailyLimit: 3, firstTime: '09:00', intervalHours: 24,
  quietStart: null, quietEnd: null, nextFireTime: null, revision: 1
}
const record = {
  id: '9007199254740998', triggerType: 'MANUAL', windowTime: 1797360000, createTime: 1797360001,
  attemptNo: 1, retryable: false, runReadable: true, runId: '9007199254740997', state: 'SUCCEEDED', message: '已完成'
}

const shell = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
const global = {
  plugins: [ElementPlus], stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true }
}
const open = (row: BotJob | AgentJob = job) => mount(ExecutionHistoryDrawer, { props: { modelValue: true, row }, global })
const button = (w: VueWrapper, name: string) => w.findAll('button').find(b => b.text().trim() === name)
const confirm = () => vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(
  'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)

describe('调度执行记录', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    jobs.hasPermission.mockReturnValue(true)
    jobs.getAgentRun.mockResolvedValue({ id: record.runId, status: 'SUCCEEDED', finalAnswer: '模拟巡检结论' })
    jobs.getAgentSteps.mockResolvedValue([])
    jobs.history.mockResolvedValue({ list: [record], total: 1 })
    jobs.getAgentTeams.mockResolvedValue([{ teamCode: 'daily', teamName: '日报团队' }])
    jobs.getAgentConfigs.mockResolvedValue([{ agentCode: 'common', agentName: '通用' },
      { agentCode: 'bot', agentName: '业务专用', executionMode: 'BUSINESS' }])
  })
  afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks() })

  it('同号岗位切换到通用任务，丢弃迟到的草稿并改用任务权限', async () => {
    let done!: (value: string) => void
    bots.history.mockResolvedValue({ list: [{ ...record, budgetState: 'USED' }], total: 1 })
    bots.draft.mockImplementationOnce(() => new Promise<string>(resolve => { done = resolve }))
    const drawer = open(bot)
    await flushPromises()
    await button(drawer, '查看草稿')!.trigger('click')
    await drawer.setProps({ row: job })
    done('私有草稿')
    await flushPromises()
    expect(jobs.history).toHaveBeenCalledWith(job.id, 1, 20)
    expect(drawer.text()).toContain('不使用个人身份')
    expect(drawer.text()).not.toContain('私有草稿')
    expect(button(drawer, '查看草稿')).toBeUndefined()
    drawer.unmount()
  })

  it('按授权打开审批后的运行，详情和步骤使用相同的长整型编号', async () => {
    jobs.history.mockResolvedValue({ list: [{ ...record, approvalHandoff: true, approvalStatus: 'APPROVED' }], total: 1 })
    const drawer = open()
    await flushPromises()
    await button(drawer, '运行 #' + record.runId)!.trigger('click')
    await flushPromises()
    expect(jobs.getAgentRun).toHaveBeenCalledWith(record.runId)
    expect(jobs.getAgentSteps).toHaveBeenCalledWith(record.runId)
    expect(drawer.text()).toContain('模拟巡检结论')
    drawer.unmount()
  })

  it('切换记录时忽略迟到的步骤，撤权后不显示旧结论', async () => {
    const next = { ...record, id: 7, runId: '191' }
    jobs.history.mockResolvedValue({ list: [next, record], total: 2 })
    jobs.getAgentRun.mockImplementation(async (id: string) => ({ id, status: 'SUCCEEDED', finalAnswer: '结论 #' + id }))
    let resolveSteps!: (value: []) => void
    jobs.getAgentSteps.mockImplementationOnce(() => new Promise<[]>(resolve => { resolveSteps = resolve }))
    const drawer = open()
    await flushPromises()
    await button(drawer, '运行 #' + record.runId)!.trigger('click')
    await flushPromises()
    await button(drawer, '运行 #191')!.trigger('click')
    await flushPromises()
    resolveSteps([])
    await flushPromises()
    expect(drawer.text()).toContain('结论 #191')
    expect(drawer.text()).not.toContain('结论 #' + record.runId)
    jobs.getAgentSteps.mockRejectedValueOnce(new Error('不可查看'))
    await button(drawer, '运行 #' + record.runId)!.trigger('click')
    await flushPromises()
    expect(drawer.text()).not.toContain('结论 #')
    drawer.unmount()
  })

  it('有查询权限但无该次明细权限时只展示编号，不发起详情或步骤请求', async () => {
    jobs.history.mockResolvedValue({ list: [{ ...record, runReadable: false }], total: 1 })
    const drawer = open()
    await flushPromises()
    expect(button(drawer, '运行 #' + record.runId)).toBeUndefined()
    expect(drawer.text()).toContain('运行 #' + record.runId + ' · 仅摘要')
    expect(jobs.getAgentRun).not.toHaveBeenCalled()
    expect(jobs.getAgentSteps).not.toHaveBeenCalled()
    drawer.unmount()
  })

  it('首次读取前已完成时通知列表刷新最近运行，重复查询同一编号不再通知', async () => {
    const drawer = open()
    await flushPromises()
    expect(drawer.emitted('success')).toHaveLength(1)
    await button(drawer, '刷新')!.trigger('click')
    await flushPromises()
    expect(drawer.emitted('success')).toHaveLength(1)
    drawer.unmount()
  })

  it('重试和取消只传当前任务与尝试编号，完整保留长整型主键', async () => {
    confirm()
    jobs.history.mockResolvedValueOnce({ list: [{ ...record, state: 'FAILED', retryable: true }], total: 1 })
      .mockResolvedValueOnce({ list: [{ ...record, id: '111', state: 'QUEUED' }], total: 2 })
    const drawer = open()
    await flushPromises()
    await button(drawer, '重试')!.trigger('click')
    await flushPromises()
    expect(jobs.retry).toHaveBeenCalledWith(job.id, record.id)
    await button(drawer, '取消执行')!.trigger('click')
    await flushPromises()
    expect(jobs.cancel).toHaveBeenCalledWith(job.id, '111')
    expect(bots.retry).not.toHaveBeenCalled()
    expect(bots.cancel).not.toHaveBeenCalled()
    drawer.unmount()
  })

  it('审批期间持续刷新，恢复后只读，完成时显示真实结束时间并停止刷新', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const handoff = { ...record, approvalHandoff: true, approvalStatus: 'APPROVED', finishTime: null }
    jobs.history.mockResolvedValueOnce({ list: [{ ...handoff, state: 'WAITING_APPROVAL', approvalStatus: 'PENDING' }], total: 1 })
      .mockResolvedValueOnce({ list: [{ ...handoff, state: 'RUNNING', message: '正在继续执行' }], total: 1 })
      .mockResolvedValueOnce({ list: [{ ...handoff, finishTime: 1797360099, message: '审批后运行已完成' }], total: 1 })
    const drawer = open()
    await flushPromises()
    expect(drawer.text()).not.toContain('结束')
    expect(drawer.text()).toContain('人工审批')
    await vi.advanceTimersByTimeAsync(10000)
    expect(drawer.text()).toContain('正在继续执行')
    expect(button(drawer, '取消执行')).toBeUndefined()
    expect(drawer.text()).not.toContain('结束')
    await vi.advanceTimersByTimeAsync(3000)
    expect(drawer.text()).toContain('审批后运行已完成')
    expect(drawer.text()).toContain('结束')
    expect(drawer.text()).toContain('运行 #' + record.runId)
    await vi.advanceTimersByTimeAsync(30000)
    expect(jobs.history).toHaveBeenCalledTimes(3)
    expect(jobs.retry).not.toHaveBeenCalled()
    expect(jobs.cancel).not.toHaveBeenCalled()
    drawer.unmount()
  })

  it('审批后失败不能从任务重试，缺失运行不会产生轮询', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    jobs.history.mockResolvedValueOnce({ list: [
      { ...record, approvalHandoff: true, state: 'FAILED', retryable: true },
      { ...record, id: 5, approvalHandoff: true, state: 'WAITING_APPROVAL', runId: null }
    ], total: 2 })
    const drawer = open()
    await flushPromises()
    expect(button(drawer, '重试')).toBeUndefined()
    await vi.advanceTimersByTimeAsync(30000)
    expect(jobs.history).toHaveBeenCalledTimes(1)
    drawer.unmount()
  })

  it('待审批的运行只能查看，查询权限不能用于取消或重试', async () => {
    jobs.hasPermission.mockImplementation((code: string) => code === 'ai:agent:query')
    jobs.history.mockResolvedValue({ list: [
      { ...record, state: 'WAITING_APPROVAL' }, { ...record, id: 3, state: 'RUNNING' },
      { ...record, id: 4, state: 'FAILED', retryable: true }
    ], total: 3 })
    const drawer = open()
    await flushPromises()
    expect(button(drawer, '取消执行')).toBeUndefined()
    expect(button(drawer, '重试')).toBeUndefined()
    expect(drawer.text()).toContain('运行 #' + record.runId)
    drawer.unmount()
  })

  it('自动化中心可预选团队，新建单个任务时不会沿用团队', async () => {
    const wrapper = mount(AgentJobForm, { global })
    expect(jobs.getAgentConfigs).not.toHaveBeenCalled()
    expect(jobs.getAgentTeams).not.toHaveBeenCalled()
    wrapper.vm.open('create', undefined, 'team')
    await flushPromises()
    expect(wrapper.text()).toContain('请选择已启用的团队')
    wrapper.vm.open('create')
    await flushPromises()
    expect(wrapper.text()).toContain('请选择 Agent')
    wrapper.unmount()
  })

  it('编辑团队任务保留团队目标，保存时清空另一编码', async () => {
    const wrapper = mount(AgentJobForm, { global })
    wrapper.vm.open('update', job)
    await flushPromises()
    expect(jobs.getAgentTeams).toHaveBeenCalledWith(1)
    expect(wrapper.text()).toContain('日报团队')
    await button(wrapper, '确定')!.trigger('click')
    await flushPromises()
    expect(jobs.update).toHaveBeenCalledWith(job.id, expect.objectContaining({ agentCode: '', teamCode: 'daily' }))
    wrapper.unmount()
  })

  it('无团队查询权时不访问团队列表，业务 Agent 不进入选项', async () => {
    jobs.hasPermission.mockReturnValue(false)
    const wrapper = mount(AgentJobForm, { global })
    wrapper.vm.open('create')
    await flushPromises()
    expect(jobs.getAgentTeams).not.toHaveBeenCalled()
    expect(wrapper.findAllComponents({ name: 'ElOption' }).map(option => option.props('value'))).toEqual(['common'])
    wrapper.unmount()
  })
})
