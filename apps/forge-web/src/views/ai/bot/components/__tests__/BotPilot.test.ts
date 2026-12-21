import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BotExecution, BotJob } from '@/api/ai/bot'
import BotActions from '../BotActions.vue'
import BotFormDialog from '../BotFormDialog.vue'
import ExecutionHistoryDrawer from '../../../components/ExecutionHistoryDrawer.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), templates: vi.fn(), save: vi.fn(), history: vi.fn(), draft: vi.fn(),
  retry: vi.fn(), cancel: vi.fn(), hasPermission: vi.fn()
}))
vi.mock('@/api/ai/agent', () => ({ agentJobApi: {} }))
vi.mock('@/api/ai/bot', () => ({ botApi: api }))
vi.mock('@/api/ai/botIdentity', () => ({ botIdentityApi: api }))
vi.mock('@/directives/permission', () => ({ hasPermission: api.hasPermission }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ userInfo: { username: '本人' } }) }))
vi.mock('../../../agent/run/components/RunDetailDrawer.vue', () => ({ default: { template: '<span />' } }))

const job: BotJob = {
  capabilities: { serviceIdentity: false, reportable: true, permissionLabel: '流程实例查询', metricLabel: '首位流程积压件数' },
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
const workflow = { capabilities: job.capabilities!, supportedTools: [],
  code: job.templateCode, name: job.templateName, description: '检查流程积压', toolName: '流程积压统计', timeoutSeconds: 30 }
const project = { capabilities: { serviceIdentity: true, reportable: false }, supportedTools: ['list_commits'],
  code: 'github-project-inspection', name: 'GitHub 项目巡检', description: '定时抽样', toolName: 'GitHub 公开仓库', timeoutSeconds: 30 }
const binding = { code: 'mcp_list_commits_0123456789abcdef0123', serviceRevision: 1 }
const identity = { id: '9007199254740988', name: '研发日报', revision: 3, dailyLimit: 10, used: 4, enabled: true, bindings: [binding] }
const projectJob = { ...job, capabilities: project.capabilities, templateCode: project.code, templateName: project.name, identityId: identity.id, identityRevision: 3 }
const options = [{ binding, toolName: 'list_commits', repository: 'example/project', title: '提交记录', authenticatedVerification: true }]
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
    api.templates.mockResolvedValue([workflow])
    api.history.mockResolvedValue({ list: [event], total: 1 })
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('应用中心预选流程巡检时仍可切换至 GitHub，重新打开后只显示当前接口授权的模板', async () => {
    const preset = { code: workflow.code, templates: [workflow, project] }
    const form = mount(BotFormDialog, { props: { modelValue: true, preset }, global })
    await flushPromises()
    expect(api.templates).not.toHaveBeenCalled()
    expect(form.findAllComponents({ name: 'ElOption' }).map(o => o.props('value'))).toEqual([workflow.code, project.code])
    expect(api.list).not.toHaveBeenCalled()
    api.list.mockResolvedValue({ online: true, list: [], options })
    const select = form.getComponent({ name: 'ElSelect' })
    select.vm.$emit('update:modelValue', project.code)
    select.vm.$emit('change', project.code)
    await flushPromises()
    expect(form.text()).toContain('请先在「服务身份」')
    expect(api.save).not.toHaveBeenCalled()
    await form.setProps({ modelValue: false, preset: undefined })
    await form.setProps({ modelValue: true })
    await flushPromises()
    expect(api.templates).toHaveBeenCalledTimes(1)
    expect(form.findAllComponents({ name: 'ElOption' }).map(o => o.props('value'))).toEqual([workflow.code])
    form.unmount()
  })

  it('应用中心打开 GitHub 新建页不默认授权，手选后仅提交服务身份编号和版本', async () => {
    api.list.mockResolvedValue({ online: true, list: [identity, { ...identity, id: '5', enabled: false }], options })
    const preset = { code: project.code, templates: [workflow, project] }
    const form = mount(BotFormDialog, { props: { modelValue: true, preset }, global })
    await flushPromises()
    expect(api.templates).not.toHaveBeenCalled()
    await click(form, '保存岗位')
    expect(api.save).not.toHaveBeenCalled()
    const picker = form.findAllComponents({ name: 'ElSelect' })[1]
    picker.vm.$emit('update:modelValue', identity.id)
    picker.vm.$emit('change', identity.id)
    await flushPromises()
    expect(form.text()).toContain('example/project')
    expect(form.text()).toContain('今日剩余 6 / 10 次')
    expect(form.text()).toContain('每轮 1 次 MCP 调用')
    await click(form, '保存岗位')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(undefined, {
      botName: project.name, templateCode: project.code, firstTime: '09:00', dailyLimit: 3,
      intervalHours: 24, revision: 0, quietStart: null, quietEnd: null, identityId: identity.id, identityRevision: 3
    })
    form.unmount()
  })

  it('授权改版后不自动沿用新版本，切换为旧模板不能夹带身份', async () => {
    api.templates.mockResolvedValue([project, workflow])
    api.list.mockResolvedValue({ online: true, list: [{ ...identity, revision: 4 }], options })
    const form = mount(BotFormDialog, { props: { modelValue: true, row: projectJob }, global })
    await flushPromises()
    expect(form.text()).toContain('原身份或授权版本已失效')
    await click(form, '保存岗位')
    expect(api.save).not.toHaveBeenCalled()
    await form.setProps({ row: undefined })
    await flushPromises()
    const [kind, picker] = form.findAllComponents({ name: 'ElSelect' })
    picker.vm.$emit('update:modelValue', identity.id)
    picker.vm.$emit('change', identity.id)
    await flushPromises()
    kind.vm.$emit('update:modelValue', job.templateCode)
    kind.vm.$emit('change', job.templateCode)
    await flushPromises()
    await click(form, '保存岗位')
    await flushPromises()
    expect(api.save.mock.calls[0][1]).not.toHaveProperty('identityId')
    expect(api.save.mock.calls[0][1].botName).toBe(job.templateName)
    form.unmount()
  })

  it('GitHub 只展示原授权下的本人结果，关闭流程汇报动作，失去调用权限仍能暂停', async () => {
    api.history.mockResolvedValue({ list: [
      { ...event, identityId: identity.id, identityRevision: 3 },
      { ...event, id: '9', identityId: identity.id, identityRevision: 2 }
    ], total: 2 })
    api.draft.mockResolvedValue('GitHub 项目巡检')
    const history = mount(ExecutionHistoryDrawer, { props: { modelValue: true, row: projectJob }, global })
    await flushPromises()
    expect(history.findAll('button').filter(b => b.text() === '查看结果')).toHaveLength(1)
    await click(history, '查看结果')
    await flushPromises()
    expect(history.text()).not.toContain('提交汇报审批')
    const actions = mount(BotActions, { props: { row: projectJob, busy: false }, global })
    expect(actions.text()).not.toContain('汇报规则')
    api.hasPermission.mockImplementation((name: string) => name !== 'ai:mcp:debug')
    const active = mount(BotActions, { props: { row: { ...projectJob, state: 'ACTIVE' }, busy: false }, global })
    expect(active.text()).toContain('暂停')
    expect(active.text()).not.toContain('试跑')
    active.unmount()
    actions.unmount()
    history.unmount()
  })

  it('新增本地模板独立声明汇报能力，模板下线仍可暂停和查历史', async () => {
    const row = { ...job, templateCode: 'local.audit', capabilities: { serviceIdentity: false, reportable: false } }
    const actions = mount(BotActions, { props: { row, busy: false }, global })
    expect(actions.text()).toContain('记录与结果')
    expect(actions.text()).toContain('试跑')
    expect(actions.text()).not.toContain('汇报规则')
    await actions.setProps({ row: { ...row, capabilities: null, state: 'ACTIVE' } })
    expect(actions.text()).toContain('暂停')
    expect(actions.text()).not.toContain('试跑')
    expect(actions.text()).not.toContain('编辑')
    actions.unmount()
  })

  it('切换服务身份模板重新核对工具范围，不能带入旧选择', async () => {
    api.list.mockResolvedValue({ online: true, list: [identity], options })
    const issues = { ...project, code: 'issues-only', name: '问题巡检', supportedTools: ['list_issues'] }
    const preset = { code: project.code, templates: [project, issues] }
    const form = mount(BotFormDialog, { props: { modelValue: true, preset }, global })
    await flushPromises()
    const [kind, picker] = form.findAllComponents({ name: 'ElSelect' })
    picker.vm.$emit('update:modelValue', identity.id)
    picker.vm.$emit('change', identity.id)
    await flushPromises()
    expect(form.text()).toContain('每轮 1 次 MCP 调用')
    kind.vm.$emit('update:modelValue', issues.code)
    kind.vm.$emit('change', issues.code)
    await flushPromises()
    expect(form.text()).toContain('请先在「服务身份」')
    expect(form.text()).not.toContain('每轮 1 次 MCP 调用')
    await click(form, '保存岗位')
    expect(api.save).not.toHaveBeenCalled()
    form.unmount()
  })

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
