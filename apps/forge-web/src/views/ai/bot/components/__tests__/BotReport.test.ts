import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { BotJob } from '@/api/ai/bot'
import type { ReportCandidates } from '@/api/ai/botReport'
import type { AgentTodo } from '@/api/ai/agent'
import BotReportDialog from '../BotReportDialog.vue'
import BotReportDrawer from '../BotReportDrawer.vue'
import TodoDetailDialog from '../../../agent/todo/components/TodoDetailDialog.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), received: vi.fn(), review: vi.fn(), rule: vi.fn(), candidates: vi.fn(), configure: vi.fn(), submit: vi.fn()
}))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: [] as string[] } })
vi.mock('@/api/ai/botReport', () => ({ botReportApi: api }))
vi.mock('@/api/system', () => ({
  getAllUsersSimple: async () => [{ id: '71', nickname: '本人' }, { id: '72', nickname: '审核人' }, { id: '73', nickname: '收件人' }]
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/directives/permission', () => ({ hasPermission: (key: string) => store.userInfo.permissions.includes(key) }))

const shell = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true }
}
const job = { capabilities: { serviceIdentity: false, reportable: true, permissionLabel: '流程实例查询', metricLabel: '首位流程积压件数' },
  id: '9007199254740999', botName: '巡检岗位', state: 'PAUSED', revision: 1 } as BotJob
const rule = { enabled: true, revision: 4, reviewerId: '72', recipientId: '73', threshold: 5, escalationId: '74' }
const choices: ReportCandidates = {
  reviewers: [{ id: '72', nickname: '审批人' }, { id: '75', nickname: '兼任' }],
  recipients: [{ id: '71', nickname: '本人' }, { id: '73', nickname: '接收人' },
    { id: '74', nickname: '升级人' }, { id: '75', nickname: '兼任' }]
}
// 检查用户实际可以选择的编号，避免只核对渲染后的文字。
const options = (form: VueWrapper, index: number) => form.findAllComponents({ name: 'ElSelect' })[index]
  .findAllComponents({ name: 'ElOption' }).map(item => item.props('value'))
const summary = {
  id: '9007199254740997', executionId: '81', ownerId: '71', recipientId: '73', reviewerId: '72',
  state: 'DONE', eventType: 'SCHEDULE', createTime: 1797360001, deliveredTime: 1797360002, approvalRunId: '191'
}
const click = async (wrapper: VueWrapper, label: string) => {
  await wrapper.findAll('button').find(el => el.text() === label)!.trigger('click')
  await flushPromises()
}

describe('BOT 汇报', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.permissions = ['ai:bot:receive', 'workflow:instance:list']
    api.rule.mockResolvedValue({ ...rule })
    api.candidates.mockResolvedValue(choices)
    api.list.mockResolvedValue({ list: [summary], total: 1 })
  })

  it('模板未提供升级指标时只显示常规人选与本模板业务权限', async () => {
    api.rule.mockResolvedValue({ ...rule, threshold: null, escalationId: null })
    const row = { ...job, capabilities: { serviceIdentity: false, reportable: true, permissionLabel: '专项阅读' } }
    const form = mount(BotReportDialog, { props: { row, modelValue: true }, global })
    await flushPromises()
    expect(form.text()).toContain('专项阅读权限')
    expect(form.text()).not.toContain('流程实例查询')
    expect(form.text()).not.toContain('升级接收人')
    expect(form.findComponent({ name: 'ElCheckbox' }).exists()).toBe(false)
    form.unmount()
  })

  it('以服务器返回的版本覆盖规则，关闭提审时清空人选和升级条件', async () => {
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    expect(api.rule).toHaveBeenCalledWith(job.id)
    expect(form.text()).toContain('升级接收人')
    await form.findComponent({ name: 'ElSwitch' }).vm.$emit('update:modelValue', false)
    await flushPromises()
    await click(form, '保存规则')
    expect(api.configure).toHaveBeenCalledWith(job.id, {
      revision: 4, enabled: false, reviewerId: null, recipientId: null, threshold: null, escalationId: null
    })
    expect(form.emitted('success')).toHaveLength(1)
    form.unmount()
  })

  it('开启原先关闭的规则时才加载人选，不允许未选完就保存', async () => {
    api.rule.mockResolvedValue({ revision: 3, enabled: false })
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    expect(api.candidates).not.toHaveBeenCalled()
    const toggle = form.findComponent({ name: 'ElSwitch' })
    toggle.vm.$emit('update:modelValue', true)
    toggle.vm.$emit('change', true)
    await flushPromises()
    expect(api.candidates).toHaveBeenCalledWith(job.id)
    expect(options(form, 0)).toEqual(['72', '75'])
    await click(form, '保存规则')
    expect(api.configure).not.toHaveBeenCalled()
    form.unmount()
  })

  it('取消升级后能将原升级接收人改为常规接收人', async () => {
    api.rule.mockResolvedValue({ ...rule, recipientId: '74', escalationId: '73' })
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    const recipient = form.findAllComponents({ name: 'ElSelect' })[1]
    expect(options(form, 1)).not.toContain('73')
    expect(options(form, 2)).not.toContain('74')
    form.findComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', false)
    await flushPromises()
    expect(options(form, 1)).toContain('73')
    recipient.vm.$emit('update:modelValue', '73')
    await click(form, '保存规则')
    expect(api.configure).toHaveBeenCalledWith(job.id, { ...rule, threshold: null, escalationId: null })
    form.unmount()
  })

  it('手动提审只提交用户标识和执行坐标，不读取或覆盖周期配置', async () => {
    api.submit.mockResolvedValue('12')
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true, executionId: summary.id }, global })
    await flushPromises()
    expect(api.rule).not.toHaveBeenCalled()
    const [reviewer, recipient] = form.findAllComponents({ name: 'ElSelect' })
    expect(api.candidates).toHaveBeenCalledWith(job.id)
    expect(options(form, 0)).toEqual(['72', '75'])
    expect(options(form, 1)).toEqual(['71', '73', '74', '75'])
    reviewer.vm.$emit('update:modelValue', '75')
    await flushPromises()
    expect(options(form, 1)).not.toContain('75')
    reviewer.vm.$emit('update:modelValue', '72')
    recipient.vm.$emit('update:modelValue', '73')
    await flushPromises()
    await click(form, '提交审批')
    expect(api.submit).toHaveBeenCalledWith(job.id, summary.id, { reviewerId: '72', recipientId: '73' })
    expect(api.configure).not.toHaveBeenCalled()
    form.unmount()
  })

  it('旧审批人失权时清空原人选，重新选择后保留常规、升级接收人和阈值', async () => {
    api.candidates.mockResolvedValue({ ...choices, reviewers: [{ id: '75', nickname: '替补' }] })
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    expect(form.text()).toContain('审批人 #72 已不可选')
    expect(options(form, 0)).toEqual(['75'])
    await click(form, '保存规则')
    expect(api.configure).not.toHaveBeenCalled()
    form.findAllComponents({ name: 'ElSelect' })[0].vm.$emit('update:modelValue', '75')
    await flushPromises()
    await click(form, '保存规则')
    expect(api.configure).toHaveBeenCalledWith(job.id, { ...rule, reviewerId: '75' })
    form.unmount()
  })

  it('无审批人时说明授权要求，刷新不会切回未过滤的人员目录', async () => {
    api.candidates.mockResolvedValueOnce({ ...choices, reviewers: [] })
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true, executionId: '81' }, global })
    await flushPromises()
    expect(form.text()).toContain('暂无可选的审批人')
    expect(form.text()).toContain('租户套餐')
    expect(options(form, 0)).toEqual([])
    await click(form, '刷新人选')
    expect(options(form, 0)).toEqual(['72', '75'])
    form.unmount()
  })

  it('候选接口失败后仍可关闭已开启的规则', async () => {
    api.candidates.mockRejectedValue(new Error('access denied'))
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    expect(form.text()).toContain('未能获取可选成员')
    form.findComponent({ name: 'ElSwitch' }).vm.$emit('update:modelValue', false)
    await flushPromises()
    await click(form, '保存规则')
    expect(api.configure).toHaveBeenCalledWith(job.id, {
      revision: 4, enabled: false, reviewerId: null, recipientId: null, threshold: null, escalationId: null
    })
    form.unmount()
  })

  it('保存前权限变化会更新候选，保留弹窗等待纠正', async () => {
    api.configure.mockRejectedValue(new Error('审批人 张三（#72）缺少 审批汇报权限'))
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true }, global })
    await flushPromises()
    api.candidates.mockResolvedValue({ ...choices, reviewers: [] })
    await click(form, '保存规则')
    expect(api.candidates).toHaveBeenCalledTimes(2)
    expect(form.text()).toContain('审批人 #72 已不可选')
    expect(form.text()).toContain('暂无可选的审批人')
    expect(form.emitted('success')).toBeUndefined()
    form.unmount()
  })

  it('切换租户后忽略迟到的审批人和接收人列表', async () => {
    let finish!: (value: ReportCandidates) => void
    api.candidates.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const form = mount(BotReportDialog, { props: { row: job, modelValue: true, executionId: '81' }, global })
    await flushPromises()
    store.tenantId = 8
    await flushPromises()
    finish(choices)
    await flushPromises()
    expect(form.emitted('update:modelValue')).toEqual([[false]])
    expect(options(form, 0)).toEqual([])
    expect(options(form, 1)).toEqual([])
    form.unmount()
  })

  it('接收者仅能看收件箱，正文按需拉取并转义，收起后再次查看必须请求后端', async () => {
    api.received.mockResolvedValueOnce('<img src=x> 采购审批').mockRejectedValueOnce(new Error('revoked'))
    const box = mount(BotReportDrawer, { props: { modelValue: true }, global })
    await flushPromises()
    expect(api.list).toHaveBeenCalledWith('inbox', 1, 20)
    expect(api.received).not.toHaveBeenCalled()
    expect(box.text()).not.toContain('我的提审')
    await click(box, '查看汇报')
    expect(api.received).toHaveBeenCalledWith(summary.id)
    expect(box.text()).toContain('<img src=x> 采购审批')
    expect(box.find('img').exists()).toBe(false)
    await click(box, '收起汇报')
    await click(box, '查看汇报')
    expect(api.received).toHaveBeenCalledTimes(2)
    expect(box.text()).toContain('汇报暂不可读')
    expect(box.text()).not.toContain('采购审批')
    box.unmount()
  })

  it('操作租户变化时清理摘要并丢弃后返回的正文', async () => {
    let finish!: (text: string) => void
    api.received.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const box = mount(BotReportDrawer, { props: { modelValue: true }, global })
    await flushPromises()
    await click(box, '查看汇报')
    store.tenantId = 8
    await flushPromises()
    finish('原租户汇报')
    await flushPromises()
    expect(box.emitted('update:modelValue')).toEqual([[false]])
    expect(box.text()).not.toContain('原租户汇报')
    expect(box.text()).not.toContain(summary.id)
    box.unmount()
  })

  it('流程查询权限撤回时立即清空已经打开的汇报和摘要', async () => {
    api.received.mockResolvedValue('受控正文')
    const box = mount(BotReportDrawer, { props: { modelValue: true }, global })
    await flushPromises()
    await click(box, '查看汇报')
    expect(box.text()).toContain('受控正文')
    store.userInfo.permissions = ['ai:bot:receive']
    await flushPromises()
    expect(box.emitted('update:modelValue')).toEqual([[false]])
    expect(box.text()).not.toContain('受控正文')
    expect(box.text()).not.toContain(summary.id)
    box.unmount()
  })

  it('提审人不能通过发件记录打开接收正文，撤权后关闭抽屉', async () => {
    store.userInfo.permissions = ['ai:bot:report']
    const box = mount(BotReportDrawer, { props: { modelValue: true }, global })
    await flushPromises()
    expect(api.list).toHaveBeenCalledWith('outbox', 1, 20)
    expect(box.text()).toContain('审批运行 #191')
    expect(box.text()).not.toContain('查看汇报')
    store.userInfo.permissions = []
    await flushPromises()
    expect(box.emitted('update:modelValue')).toEqual([[false]])
    box.unmount()
  })

  it('仅在未处理的汇报待办预览正文，切换到其他待办不带出旧正文', async () => {
    const todo = { id: 1, runId: 191, botReport: true, status: 'PENDING' } as AgentTodo
    api.review.mockResolvedValue('受控内容')
    const detail = mount(TodoDetailDialog, { props: { modelValue: true, todo }, global })
    await flushPromises()
    expect(api.review).toHaveBeenCalledWith(191)
    expect(detail.text()).toContain('受控内容')
    await detail.setProps({ todo: { ...todo, status: 'REJECTED' } })
    await flushPromises()
    expect(detail.text()).not.toContain('受控内容')
    await detail.setProps({ todo: { ...todo, botReport: false } })
    expect(api.review).toHaveBeenCalledTimes(1)
    detail.unmount()
  })
})
