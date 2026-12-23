import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import WorkflowApprovalEntry from '../WorkflowApprovalEntry.vue'
import WorkflowApprovalLink from '../WorkflowApprovalLink.vue'

const api = vi.hoisted(() => ({ getApprovalEntry: vi.fn() }))
const message = vi.hoisted(() => ({ info: vi.fn(), warning: vi.fn(), error: vi.fn() }))
const hasAll = vi.hoisted(() => vi.fn())
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: api }))
vi.mock('@/directives/permission', () => ({ hasAllPermissions: hasAll }))
vi.mock('element-plus', async importOriginal => ({
  ...await importOriginal<typeof import('element-plus')>(), ElMessage: message
}))
vi.mock('../../task/components/TaskDetailDrawer.vue', () => ({
  __esModule: true,
  default: {
    props: ['initialTaskId', 'approvalBusinessKey', 'expectedInstanceId'],
    template: '<aside class="task">{{ initialTaskId }} {{ approvalBusinessKey }} {{ expectedInstanceId }}<button class="stale" @click="$emit(\'stale\')" /><button class="success" @click="$emit(\'success\')" /></aside>'
  }
}))
vi.mock('../../instance/components/InstanceDetailDrawer.vue', () => ({
  __esModule: true,
  default: {
    props: { instanceId: String, readOnly: Boolean },
    template: '<aside class="detail">{{ instanceId }} {{ readOnly }}</aside>'
  }
}))

const row = { id: '42', processInstanceId: '1234567890123456789', processNo: 'SP-42' }
const task = { taskId: '7890123456789012345', taskName: '财务', createTime: '2026-11-01 08:00:00' }
const entry = { instanceId: row.processInstanceId, ended: false, tasks: [task], missingTaskPermission: false }
const stubs = {
  ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' },
  ElButton: { template: '<button><slot /></button>' }
}

function render(bizType = 'project') {
  return mount(WorkflowApprovalEntry, { props: { bizType }, global: { stubs } })
}

beforeEach(() => {
  vi.resetAllMocks()
  hasAll.mockReturnValue(true)
  api.getApprovalEntry.mockResolvedValue(entry)
})
afterEach(() => { vi.useRealTimers() })

describe('业务审批编号', () => {
  it('只在有实例及两项查看权限时提供链接，缺号可查看，不发逐行请求', async () => {
    const wrapper = mount(WorkflowApprovalLink, {
      props: { row, permission: 'demo:project:query' }, global: { stubs }
    })
    expect(hasAll).toHaveBeenCalledWith(['demo:project:query', 'workflow:instance:query'])
    expect(wrapper.get('button').text()).toBe('SP-42')
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('open')).toEqual([[row]])
    await wrapper.setProps({ row: { ...row, processNo: '' } })
    expect(wrapper.get('button').text()).toBe('查看审批')
    hasAll.mockReturnValue(false)
    await wrapper.setProps({ row })
    expect(wrapper.find('button').exists()).toBe(false)
    expect(wrapper.text()).toBe('SP-42')
    hasAll.mockReturnValue(true)
    await wrapper.setProps({ row: { id: '42' } })
    expect(wrapper.text()).toBe('-')
    expect(api.getApprovalEntry).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('单一待办直达本人任务并传递完整业务键，转办后自动重查一次进入只读详情', async () => {
    const wrapper = render()
    await wrapper.vm.open(row)
    await flushPromises()
    expect(api.getApprovalEntry).toHaveBeenCalledWith(row.processInstanceId, 'project:42', expect.any(AbortSignal))
    expect(wrapper.get('.task').text()).toBe(`${task.taskId} project:42 ${row.processInstanceId}`)
    api.getApprovalEntry.mockResolvedValueOnce({ ...entry, tasks: [] })
    await wrapper.get('.stale').trigger('click')
    await flushPromises()
    expect(wrapper.find('.task').exists()).toBe(false)
    expect(wrapper.get('.detail').text()).toBe(`${row.processInstanceId} true`)
    expect(wrapper.emitted('refresh')).toHaveLength(1)
    wrapper.unmount()
  })

  it('并行同名节点必须显式选择，选中的任务 ID 和合同绑定保持精度', async () => {
    const wrapper = render('contract')
    api.getApprovalEntry.mockResolvedValueOnce({ ...entry, tasks: [task, { ...task, taskId: '99' }] })
    await wrapper.vm.open(row)
    expect(wrapper.find('.task').exists()).toBe(false)
    const buttons = wrapper.findAll('button')
    expect(buttons).toHaveLength(2)
    await buttons[1].trigger('click')
    await flushPromises()
    expect(wrapper.get('.task').text()).toBe(`99 contract:42 ${row.processInstanceId}`)
    wrapper.unmount()
  })

  it('缺少办理权限提示并只读，接口失败时不降级为详情', async () => {
    const wrapper = render()
    api.getApprovalEntry.mockResolvedValueOnce({ ...entry, tasks: [], missingTaskPermission: true })
    await wrapper.vm.open(row)
    await flushPromises()
    expect(message.warning).toHaveBeenCalledOnce()
    expect(wrapper.find('.detail').exists()).toBe(true)
    api.getApprovalEntry.mockRejectedValueOnce(new Error('失效绑定'))
    await wrapper.vm.open(row)
    await flushPromises()
    expect(message.error).toHaveBeenCalledOnce()
    expect(wrapper.find('aside').exists()).toBe(false)
    wrapper.unmount()
  })

  it('快速切换行时只接受最后一次查询，不能用旧任务覆盖新单据', async () => {
    const wrapper = render()
    let finish!: (response: typeof entry) => void
    api.getApprovalEntry.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...entry, instanceId: '22', tasks: [] })
    const first = wrapper.vm.open(row)
    await wrapper.vm.open({ id: '2', processInstanceId: '22' })
    finish(entry)
    await first
    await flushPromises()
    expect(wrapper.get('.detail').text()).toBe('22 true')
    expect(wrapper.find('.task').exists()).toBe(false)
    wrapper.unmount()
  })

  it('处理成功先刷新，实例结束后仅补查一次', async () => {
    const wrapper = render()
    await wrapper.vm.open(row)
    await flushPromises()
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    api.getApprovalEntry.mockResolvedValueOnce({ ...entry, ended: true, tasks: [] })
    await wrapper.get('.success').trigger('click')
    expect(wrapper.emitted('success')).toHaveLength(1)
    await vi.advanceTimersByTimeAsync(5000)
    expect(wrapper.emitted('refresh')).toHaveLength(1)
    wrapper.unmount()
  })
})
